"""Testes dos scripts dos hooks. Rodar da raiz do projeto:

    python3 -m unittest discover -s hooks -v

Não tocam no ~/.claude de verdade: usam pastas temporárias.
"""
import json
import os
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

AQUI = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, AQUI)

import chaleira  # noqa: E402
import configurar_hooks  # noqa: E402

HOOK = "/opt/chaleira/hooks/chaleira.py"
CONFIGURAR = os.path.join(AQUI, "configurar_hooks.py")


def comandos(settings, evento):
    return [h["command"] for g in settings["hooks"].get(evento, []) for h in g["hooks"]]


class DesiredTest(unittest.TestCase):
    """configurar_hooks.desired: o settings.json que queremos, sem estragar o resto."""

    def test_settings_vazio_ganha_todos_os_hooks(self):
        novo, removidos, _ = configurar_hooks.desired({}, HOOK)
        self.assertEqual(set(novo["hooks"]), set(configurar_hooks.EVENTS))
        self.assertEqual(comandos(novo, "Stop"), [f'python3 "{HOOK}" hook done'])
        self.assertEqual(removidos, 0)

    def test_nao_altera_o_dicionario_original(self):
        original = {"hooks": {"Stop": [{"hooks": [{"type": "command", "command": "meu.sh"}]}]}}
        copia = json.loads(json.dumps(original))
        configurar_hooks.desired(original, HOOK)
        self.assertEqual(original, copia)

    def test_preserva_outros_hooks_e_configuracoes(self):
        settings = {
            "model": "opus",
            "hooks": {
                "Stop": [{"matcher": "", "hooks": [{"type": "command", "command": "meu-aviso.sh"}]}],
                "PreToolUse": [{"hooks": [{"type": "command", "command": "checa.sh"}]}],
            },
        }
        novo, _, _ = configurar_hooks.desired(settings, HOOK)
        self.assertEqual(novo["model"], "opus")
        self.assertIn("meu-aviso.sh", comandos(novo, "Stop"))
        self.assertIn(f'python3 "{HOOK}" hook done', comandos(novo, "Stop"))
        self.assertEqual(comandos(novo, "PreToolUse"), ["checa.sh", f'python3 "{HOOK}" hook working'])

    def test_hooks_do_bash_tem_matcher(self):
        novo, _, _ = configurar_hooks.desired({}, HOOK)
        self.assertEqual([g.get("matcher") for g in novo["hooks"]["PostToolUseFailure"]], ["Bash"])
        # Antes do Edit/Write também: o hook guarda a cópia do arquivo
        self.assertEqual([g.get("matcher") for g in novo["hooks"]["PreToolUse"]],
                         ["Bash|Write|Edit|MultiEdit|NotebookEdit"])
        self.assertNotIn("matcher", novo["hooks"]["PostToolUse"][0])  # Edit/Write também passam por ele

    def test_aplicar_duas_vezes_da_o_mesmo_resultado(self):
        # É isso que faz o instalar.sh dizer "já configurados" na segunda vez
        settings = {"hooks": {"Stop": [{"hooks": [{"type": "command", "command": "meu-aviso.sh"}]}]}}
        uma, _, _ = configurar_hooks.desired(settings, HOOK)
        duas, removidos, _ = configurar_hooks.desired(uma, HOOK)
        self.assertEqual(uma, duas)
        self.assertEqual(removidos, len(configurar_hooks.EVENTS))

    def test_troca_hooks_antigos_e_de_outro_caminho(self):
        settings = {"hooks": {
            "Stop": [{"hooks": [{"type": "command", "command": "python3 ~/.claude/clawd.py hook done"}]}],
            "Notification": [{"hooks": [{"type": "command", "command": 'python3 "/velho/chaleira.py" hook waiting'}]}],
        }}
        novo, removidos, _ = configurar_hooks.desired(settings, HOOK)
        self.assertEqual(removidos, 2)
        self.assertEqual(comandos(novo, "Stop"), [f'python3 "{HOOK}" hook done'])
        self.assertEqual(comandos(novo, "Notification"), [f'python3 "{HOOK}" hook waiting'])

    def test_grupo_misto_mantem_so_o_hook_do_usuario(self):
        settings = {"hooks": {"Stop": [{"hooks": [
            {"type": "command", "command": "meu-aviso.sh"},
            {"type": "command", "command": "python3 ~/.claude/clawd.py hook done"},
        ]}]}}
        novo, removidos, _ = configurar_hooks.desired(settings, HOOK)
        self.assertEqual(removidos, 1)
        self.assertEqual(comandos(novo, "Stop"), ["meu-aviso.sh", f'python3 "{HOOK}" hook done'])

    def test_migra_status_line_do_clawd(self):
        settings = {"statusLine": {"type": "command", "command": "python3 ~/.claude/clawd.py statusline"}}
        novo, _, migrou = configurar_hooks.desired(settings, HOOK)
        self.assertTrue(migrou)
        self.assertEqual(novo["statusLine"]["command"], f'python3 "{HOOK}" statusline')

    def test_nao_mexe_em_status_line_de_outro_programa(self):
        settings = {"statusLine": {"type": "command", "command": "minha-statusline.sh"}}
        novo, _, migrou = configurar_hooks.desired(settings, HOOK)
        self.assertFalse(migrou)
        self.assertEqual(novo["statusLine"]["command"], "minha-statusline.sh")


class ConfigurarHooksScriptTest(unittest.TestCase):
    """O script inteiro, como o instalar.sh chama, num settings.json temporário."""

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.settings = os.path.join(self.dir.name, ".claude", "settings.json")

    def tearDown(self):
        self.dir.cleanup()

    def rodar(self, *args):
        env = dict(os.environ, CHALEIRA_SETTINGS=self.settings)
        return subprocess.run([sys.executable, CONFIGURAR, HOOK, *args],
                              env=env, capture_output=True, text=True)

    def escrever(self, texto):
        os.makedirs(os.path.dirname(self.settings), exist_ok=True)
        with open(self.settings, "w") as f:
            f.write(texto)

    def ler(self):
        with open(self.settings) as f:
            return f.read()

    def test_sem_aplicar_so_mostra_e_nao_cria_nada(self):
        r = self.rodar()
        self.assertEqual(r.returncode, 1)
        self.assertFalse(os.path.exists(self.settings))

    def test_cria_settings_do_zero(self):
        r = self.rodar("--aplicar")
        self.assertEqual(r.returncode, 0)
        self.assertEqual(set(json.loads(self.ler())["hooks"]), set(configurar_hooks.EVENTS))
        self.assertFalse(os.path.exists(self.settings + ".chaleira-bak"))  # não havia o que salvar

    def test_faz_backup_do_arquivo_anterior(self):
        anterior = '{"model": "opus"}\n'
        self.escrever(anterior)
        self.assertEqual(self.rodar("--aplicar").returncode, 0)
        with open(self.settings + ".chaleira-bak") as f:
            self.assertEqual(f.read(), anterior)
        self.assertEqual(json.loads(self.ler())["model"], "opus")

    def test_segunda_vez_diz_que_ja_esta_configurado(self):
        self.rodar("--aplicar")
        r = self.rodar()
        self.assertEqual(r.returncode, 0)
        self.assertIn("já configurados", r.stdout)

    def test_json_invalido_nao_e_alterado(self):
        self.escrever("{isto não é json")
        r = self.rodar("--aplicar")
        self.assertEqual(r.returncode, 2)
        self.assertEqual(self.ler(), "{isto não é json")
        self.assertFalse(os.path.exists(self.settings + ".chaleira-bak"))


class HookTest(unittest.TestCase):
    """chaleira.py: o arquivo de estado que o app lê."""

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.patches = [
            mock.patch.object(chaleira, "STATE_DIR", self.dir.name),
            mock.patch.object(chaleira, "detect_ide", return_value=None),
            mock.patch.object(chaleira, "claude_process", return_value=None),
            # Os testes podem rodar de dentro de uma sessão do Claude Code: sem as variáveis dela
            mock.patch.dict(os.environ),
        ]
        for p in self.patches:
            p.start()
        for var in ("CLAUDE_PROJECT_DIR", "CLAUDE_CODE_ENTRYPOINT"):
            os.environ.pop(var, None)

    def tearDown(self):
        for p in self.patches:
            p.stop()
        self.dir.cleanup()

    def estado(self, sid="s1"):
        with open(os.path.join(self.dir.name, sid)) as f:
            return json.load(f)

    def test_working_grava_estado_pasta_e_pedidos(self):
        chaleira.hook("working", {"session_id": "s1", "cwd": "/tmp/meu-projeto", "prompt": "primeiro"})
        chaleira.hook("working", {"session_id": "s1", "prompt": "segundo"})
        st = self.estado()
        self.assertEqual(st["state"], "working")
        self.assertEqual(st["cwd"], "/tmp/meu-projeto")
        self.assertEqual(st["first"], "primeiro")
        self.assertEqual(st["last"], "segundo")

    def test_done_mantem_os_pedidos(self):
        chaleira.hook("working", {"session_id": "s1", "prompt": "faz isso"})
        chaleira.hook("done", {"session_id": "s1"})
        st = self.estado()
        self.assertEqual(st["state"], "done")
        self.assertEqual(st["first"], "faz isso")

    def test_grava_a_raiz_do_projeto_que_nao_muda_com_cd(self):
        os.environ["CLAUDE_PROJECT_DIR"] = "/tmp/meu-projeto"
        chaleira.hook("working", {"session_id": "s1", "cwd": "/tmp/meu-projeto/src"})
        st = self.estado()
        self.assertEqual(st["cwd"], "/tmp/meu-projeto/src")
        self.assertEqual(st["project_dir"], "/tmp/meu-projeto")

    def test_sem_a_variavel_nao_grava_a_raiz(self):
        chaleira.hook("working", {"session_id": "s1", "cwd": "/tmp/meu-projeto"})
        self.assertNotIn("project_dir", self.estado())

    def test_marca_sessao_do_chat_do_vscode(self):
        os.environ["CLAUDE_CODE_ENTRYPOINT"] = "claude-vscode"
        chaleira.hook("working", {"session_id": "s1"})
        self.assertTrue(self.estado()["chat"])

    def test_sessao_do_terminal_nao_e_chat(self):
        os.environ["CLAUDE_CODE_ENTRYPOINT"] = "cli"
        chaleira.hook("working", {"session_id": "s1"})
        self.assertNotIn("chat", self.estado())

    def test_grava_o_processo_do_claude(self):
        with mock.patch.object(chaleira, "claude_process", return_value=(4321, 98765, 4300)):
            chaleira.hook("working", {"session_id": "s1"})
        st = self.estado()
        self.assertEqual((st["pid"], st["pid_start"], st["parent_pid"]), (4321, 98765, 4300))

    def test_sem_processo_achado_nao_grava_pid(self):
        chaleira.hook("working", {"session_id": "s1"})
        self.assertNotIn("pid", self.estado())

    def test_end_apaga_o_arquivo(self):
        chaleira.hook("working", {"session_id": "s1"})
        chaleira.hook("end", {"session_id": "s1"})
        # Sobra só a subpasta de trabalho, vazia (o app ignora pastas)
        self.assertEqual(os.listdir(self.dir.name), [chaleira.WORK_SUBDIR])
        self.assertEqual(os.listdir(os.path.join(self.dir.name, chaleira.WORK_SUBDIR)), [])

    def editou(self, ferramenta, caminho, campo="file_path", sid="s1"):
        chaleira.hook("working", {"session_id": sid, "tool_name": ferramenta,
                                  "tool_input": {campo: caminho}})

    def test_guarda_os_arquivos_editados(self):
        self.editou("Write", "/tmp/meu-projeto/novo.txt")
        self.editou("Edit", "/tmp/meu-projeto/App.java")
        self.editou("NotebookEdit", "/tmp/meu-projeto/analise.ipynb", campo="notebook_path")
        self.assertEqual(self.estado()["files"], ["/tmp/meu-projeto/novo.txt",
                                                  "/tmp/meu-projeto/App.java",
                                                  "/tmp/meu-projeto/analise.ipynb"])

    def test_arquivo_editado_de_novo_vai_para_o_fim_sem_repetir(self):
        self.editou("Edit", "/tmp/a.txt")
        self.editou("Edit", "/tmp/b.txt")
        self.editou("Edit", "/tmp/a.txt")
        self.assertEqual(self.estado()["files"], ["/tmp/b.txt", "/tmp/a.txt"])

    def test_lista_guarda_so_os_mais_recentes(self):
        for i in range(chaleira.MAX_FILES + 5):
            self.editou("Edit", f"/tmp/arquivo{i}.txt")
        files = self.estado()["files"]
        self.assertEqual(len(files), chaleira.MAX_FILES)
        self.assertEqual(files[-1], f"/tmp/arquivo{chaleira.MAX_FILES + 4}.txt")
        self.assertEqual(files[0], "/tmp/arquivo5.txt")

    def test_outras_ferramentas_e_entradas_estranhas_nao_entram_na_lista(self):
        chaleira.hook("working", {"session_id": "s1", "tool_name": "Bash",
                                  "tool_input": {"command": "ls", "file_path": "/tmp/x"}})
        self.editou("Read", "/tmp/lido.txt")
        self.editou("Edit", "relativo.txt")                 # caminho não absoluto
        chaleira.hook("working", {"session_id": "s1", "tool_name": "Edit", "tool_input": "?"})
        chaleira.hook("working", {"session_id": "s1", "tool_name": "Edit"})
        self.assertNotIn("files", self.estado())

    def test_done_mantem_a_lista(self):
        self.editou("Edit", "/tmp/a.txt")
        chaleira.hook("done", {"session_id": "s1"})
        self.assertEqual(self.estado()["files"], ["/tmp/a.txt"])

    def test_pedido_novo_comeca_a_lista_do_zero_e_mantem_os_repositorios(self):
        repo = self.repositorio("meu-repo")
        self.editou("Edit", os.path.join(repo, "src", "Service.java"))
        chaleira.hook("done", {"session_id": "s1"})
        chaleira.hook("working", {"session_id": "s1", "prompt": "agora o controller"})
        st = self.estado()
        self.assertNotIn("files", st)
        self.assertEqual(st["repos"], [repo])
        self.editou("Edit", os.path.join(repo, "src", "Controller.java"))
        self.assertEqual(self.estado()["files"], [os.path.join(repo, "src", "Controller.java")])

    def test_lembrete_do_sistema_nao_zera_a_lista(self):
        self.editou("Edit", "/tmp/a.txt")
        chaleira.hook("working", {"session_id": "s1", "prompt": "<system-reminder>x</system-reminder>"})
        self.assertEqual(self.estado()["files"], ["/tmp/a.txt"])

    # "prev_files": os arquivos do último pedido que mudou algo, para o "Diff anterior" do painel

    def pedido(self, texto):
        chaleira.hook("working", {"session_id": "s1", "prompt": texto})

    def test_primeiro_pedido_nao_tem_lista_anterior(self):
        self.pedido("primeiro")
        self.editou("Edit", "/tmp/a.txt")
        self.assertNotIn("prev_files", self.estado())

    def test_pedido_novo_guarda_a_lista_do_anterior(self):
        self.pedido("muda o a e o b")
        self.editou("Edit", "/tmp/a.txt")
        self.editou("Edit", "/tmp/b.txt")
        self.pedido("gera a descrição do PR")
        st = self.estado()
        self.assertNotIn("files", st)
        self.assertEqual(st["prev_files"], ["/tmp/a.txt", "/tmp/b.txt"])

    def test_pedidos_sem_mudanca_mantem_a_lista_anterior(self):
        self.pedido("muda o a")
        self.editou("Edit", "/tmp/a.txt")
        self.pedido("só uma pergunta")
        self.pedido("outra pergunta")
        st = self.estado()
        self.assertNotIn("files", st)
        self.assertEqual(st["prev_files"], ["/tmp/a.txt"])

    def test_pedido_com_mudanca_troca_a_lista_anterior(self):
        self.pedido("muda o a")
        self.editou("Edit", "/tmp/a.txt")
        self.pedido("muda o b")
        self.editou("Edit", "/tmp/b.txt")
        self.pedido("muda o c")
        self.assertEqual(self.estado()["prev_files"], ["/tmp/b.txt"])
        self.editou("Edit", "/tmp/c.txt")
        st = self.estado()
        self.assertEqual(st["files"], ["/tmp/c.txt"])
        self.assertEqual(st["prev_files"], ["/tmp/b.txt"])  # só muda no próximo pedido

    def test_lembrete_do_sistema_nao_mexe_na_lista_anterior(self):
        self.pedido("muda o a")
        self.editou("Edit", "/tmp/a.txt")
        self.pedido("muda o b")
        self.editou("Edit", "/tmp/b.txt")
        chaleira.hook("working", {"session_id": "s1", "prompt": "<system-reminder>x</system-reminder>"})
        st = self.estado()
        self.assertEqual(st["files"], ["/tmp/b.txt"])
        self.assertEqual(st["prev_files"], ["/tmp/a.txt"])

    def repositorio(self, nome, git=False):
        """Uma pasta com .git e um arquivo commitado. Sem git=True, só a pasta .git (basta para
        achar a raiz); com git=True, um repositório de verdade, para o git status."""
        raiz = os.path.join(self.dir.name, "repos", nome)
        os.makedirs(os.path.join(raiz, "src"))
        with open(os.path.join(raiz, "src", "App.java"), "w") as f:
            f.write("class App {}\n")
        if not git:
            os.makedirs(os.path.join(raiz, ".git"))
            return raiz
        for args in (["init", "-q"], ["add", "."],
                     ["-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "inicio"]):
            subprocess.run(["git", "-C", raiz, *args], check=True, capture_output=True)
        return raiz

    def bash(self, comando, evento="PostToolUse", cwd=None, sid="s1", uso="toolu_1"):
        data = {"session_id": sid, "hook_event_name": evento, "tool_name": "Bash",
                "tool_input": {"command": comando}, "tool_use_id": uso}
        if cwd:
            data["cwd"] = cwd
        chaleira.hook("working", data)

    def escrever(self, caminho, texto, antigo=False):
        os.makedirs(os.path.dirname(caminho), exist_ok=True)
        with open(caminho, "w") as f:
            f.write(texto)
        if antigo:  # mudado à mão antes do comando
            os.utime(caminho, (1_000_000_000, 1_000_000_000))

    # ---- quais repositórios um comando pode ter mexido ----

    def citados(self, comando, cwd=None):
        data = {"tool_name": "Bash", "tool_input": {"command": comando}}
        if cwd:
            data["cwd"] = cwd
        return chaleira.touched_repos(data)

    def test_repositorio_citado_num_cd(self):
        repo = self.repositorio("outro-repo")
        self.assertEqual(self.citados(f"cd {repo} && git apply /tmp/scratchpad/mudanca.diff"), [repo])

    def test_repositorio_da_pasta_do_comando(self):
        repo = self.repositorio("meu-projeto")
        self.assertEqual(self.citados("npm run format", cwd=os.path.join(repo, "src")), [repo])

    def test_caminho_relativo_que_existe_na_pasta_do_comando(self):
        repo, outro = self.repositorio("meu-projeto"), self.repositorio("outro")
        self.assertEqual(self.citados("cp src/App.java ../outro/src/", cwd=repo), [repo, outro])

    def test_arquivo_ainda_nao_criado_dentro_de_um_repositorio(self):
        repo = self.repositorio("meu-projeto")
        self.assertEqual(self.citados(f"cp /tmp/novo.txt {repo}/src/sub/novo.txt"), [repo])

    def test_opcao_com_caminho_e_til(self):
        repo = self.repositorio("meu-projeto")
        self.assertEqual(self.citados(f"git --git-dir={repo}/.git status"), [repo])
        with mock.patch.dict(os.environ, {"HOME": os.path.dirname(repo)}):
            self.assertEqual(self.citados("ls ~/meu-projeto/src"), [repo])

    def test_comandos_sem_repositorio(self):
        self.repositorio("meu-projeto")
        self.assertEqual(self.citados("ls"), [])
        self.assertEqual(self.citados("git status && echo main", cwd=self.dir.name), [])  # palavras soltas
        self.assertEqual(self.citados("cat $R/src/App.java"), [])                         # variável do shell
        self.assertEqual(self.citados("cat /tmp/nao-existe-de-jeito-nenhum/x.txt"), [])   # fora de repositório
        self.assertEqual(self.citados("echo 'aspas sem fechar"), [])

    def test_repositorio_na_pasta_pessoal_nao_conta(self):
        repo = self.repositorio("casa")
        with mock.patch.dict(os.environ, {"HOME": repo}):
            self.assertIsNone(chaleira.git_root(os.path.join(repo, "src", "App.java")))

    # ---- o que mudou durante o comando ----

    def test_comando_que_muda_arquivos_guarda_os_arquivos_e_o_repositorio(self):
        """O caso real: o patch muda arquivos que não aparecem no comando."""
        repo = self.repositorio("outro-repo", git=True)
        self.bash(f"cd {repo} && git apply /tmp/mudanca.diff", evento="PreToolUse")
        self.escrever(os.path.join(repo, "src", "App.java"), "class App { int x; }\n")
        self.escrever(os.path.join(repo, "src", "Novo.java"), "class Novo {}\n")
        self.bash(f"cd {repo} && git apply /tmp/mudanca.diff")
        st = self.estado()
        self.assertEqual(sorted(st["files"]), [os.path.join(repo, "src", "App.java"),
                                               os.path.join(repo, "src", "Novo.java")])
        self.assertEqual(st["repos"], [repo])
        self.assertNotIn("running", st)  # o início do comando já foi usado

    def test_pendente_de_antes_do_comando_nao_entra(self):
        """Mudança feita à mão (ou por outra sessão) antes do comando: fica só no grupo do repositório."""
        repo = self.repositorio("meu-projeto", git=True)
        self.escrever(os.path.join(repo, "src", "App.java"), "class App { /* à mão */ }\n", antigo=True)
        self.escrever(os.path.join(repo, "src", "Mao.java"), "class Mao {}\n", antigo=True)
        self.bash("mvn test", evento="PreToolUse", cwd=repo)
        self.bash("mvn test", cwd=repo)
        st = self.estado()
        self.assertNotIn("files", st)
        self.assertNotIn("repos", st)

    def test_comando_que_falha_tambem_conta(self):
        repo = self.repositorio("meu-projeto", git=True)
        self.bash("./formatar.sh", evento="PreToolUse", cwd=repo)
        self.escrever(os.path.join(repo, "src", "App.java"), "class App {  }\n")
        self.bash("./formatar.sh", evento="PostToolUseFailure", cwd=repo)
        self.assertEqual(self.estado()["files"], [os.path.join(repo, "src", "App.java")])

    def test_sem_o_inicio_do_comando_nao_procura_mudancas(self):
        """Hook antigo no PreToolUse (ou nenhum): sem a hora de início, nada é atribuído à sessão."""
        repo = self.repositorio("meu-projeto", git=True)
        self.escrever(os.path.join(repo, "src", "App.java"), "class App { int y; }\n")
        self.bash("ls", cwd=repo)
        self.assertNotIn("files", self.estado())

    def test_cada_comando_usa_o_proprio_inicio(self):
        repo = self.repositorio("meu-projeto", git=True)
        self.bash("sleep 1", evento="PreToolUse", cwd=repo, uso="toolu_a")
        self.bash("echo", evento="PreToolUse", cwd=repo, uso="toolu_b")
        self.assertEqual(set(self.estado()["running"]), {"toolu_a", "toolu_b"})
        self.bash("echo", cwd=repo, uso="toolu_b")
        self.assertEqual(set(self.estado()["running"]), {"toolu_a"})

    def test_guarda_o_inicio_de_poucos_comandos(self):
        for i in range(chaleira.MAX_RUNNING + 3):
            self.bash("ls", evento="PreToolUse", uso=f"toolu_{i}")
        running = self.estado()["running"]
        self.assertEqual(len(running), chaleira.MAX_RUNNING)
        self.assertIn(f"toolu_{chaleira.MAX_RUNNING + 2}", running)
        self.assertNotIn("toolu_0", running)

    def test_pendentes_tiram_os_apagados_e_seguem_os_renomeados(self):
        repo = self.repositorio("meu-projeto", git=True)
        subprocess.run(["git", "-C", repo, "mv", "src/App.java", "src/Principal.java"], check=True)
        self.escrever(os.path.join(repo, "novo dir", "a b.txt"), "x\n")
        self.assertEqual(sorted(chaleira.pending_files(repo)),
                         [os.path.join(repo, "novo dir", "a b.txt"), os.path.join(repo, "src", "Principal.java")])
        subprocess.run(["git", "-C", repo, "rm", "-q", "--cached", "src/Principal.java"], check=True)
        os.remove(os.path.join(repo, "src", "Principal.java"))
        self.assertEqual(chaleira.pending_files(repo), [os.path.join(repo, "novo dir", "a b.txt")])

    def test_pasta_que_nao_e_repositorio_nao_tem_pendentes(self):
        self.assertEqual(chaleira.pending_files(self.dir.name), [])

    def test_edit_guarda_o_repositorio_do_arquivo(self):
        repo = self.repositorio("meu-projeto")
        self.editou("Edit", os.path.join(repo, "src", "App.java"))
        self.editou("Edit", "/tmp/fora-de-repositorio.txt")
        self.assertEqual(self.estado()["repos"], [repo])

    def test_repositorios_sem_repetir_o_mais_recente_por_ultimo(self):
        a, b = self.repositorio("a"), self.repositorio("b")
        self.editou("Edit", os.path.join(a, "src", "App.java"))
        self.editou("Edit", os.path.join(b, "src", "App.java"))
        self.editou("Edit", os.path.join(a, "src", "Outro.java"))
        self.assertEqual(self.estado()["repos"], [b, a])

    def test_guarda_so_os_repositorios_mais_recentes(self):
        repos = [self.repositorio(f"r{i}") for i in range(chaleira.MAX_REPOS + 2)]
        for r in repos:
            self.editou("Edit", os.path.join(r, "src", "App.java"))
        self.assertEqual(self.estado()["repos"], repos[-chaleira.MAX_REPOS:])

    def test_gravacao_nao_deixa_arquivo_solto_na_pasta_de_estado(self):
        self.editou("Edit", "/tmp/a.txt")
        self.editou("Edit", "/tmp/a.txt", sid="s2")
        soltos = [n for n in os.listdir(self.dir.name)
                  if os.path.isfile(os.path.join(self.dir.name, n))]
        self.assertEqual(sorted(soltos), ["s1", "s2"])
        trabalho = os.listdir(os.path.join(self.dir.name, chaleira.WORK_SUBDIR))
        self.assertEqual(sorted(trabalho), ["s1.lock", "s2.lock"])  # nenhum temporário sobrando

    def test_hooks_em_paralelo_nao_perdem_arquivos(self):
        """Vários PostToolUse ao mesmo tempo, em processos separados, como no Claude Code."""
        script = os.path.join(AQUI, "chaleira.py")
        env = dict(os.environ, HOME=self.dir.name)
        procs = []
        for i in range(10):
            data = json.dumps({"session_id": "s1", "tool_name": "Edit",
                               "tool_input": {"file_path": f"/tmp/paralelo{i}.txt"}})
            p = subprocess.Popen([sys.executable, script, "hook", "working"],
                                 stdin=subprocess.PIPE, env=env)
            p.stdin.write(data.encode())
            p.stdin.close()
            procs.append(p)
        for p in procs:
            self.assertEqual(p.wait(timeout=30), 0)
        with open(os.path.join(self.dir.name, ".claude", "chaleira-state", "s1")) as f:
            files = json.load(f)["files"]
        self.assertEqual(sorted(files), sorted(f"/tmp/paralelo{i}.txt" for i in range(10)))

    def test_end_sem_arquivo_nao_falha(self):
        chaleira.hook("end", {"session_id": "nunca-existiu"})

    def test_ignora_lembretes_do_sistema_como_pedido(self):
        chaleira.hook("working", {"session_id": "s1", "prompt": "<system-reminder>x</system-reminder>"})
        self.assertNotIn("first", self.estado())

    def test_session_id_nao_escapa_da_pasta(self):
        self.assertEqual(chaleira.state_file("../../etc/passwd"),
                         os.path.join(self.dir.name, "etcpasswd"))
        self.assertEqual(chaleira.state_file(""), os.path.join(self.dir.name, "default"))

    # ---- o "antes" do pedido ----

    def pasta_do_pedido(self, which=chaleira.CURRENT, sid="s1"):
        return os.path.join(self.dir.name, chaleira.REQUESTS_SUBDIR, sid, which)

    def manifesto(self, which=chaleira.CURRENT, sid="s1"):
        with open(os.path.join(self.pasta_do_pedido(which, sid), chaleira.MANIFEST)) as f:
            return json.load(f)["files"]

    def copia(self, entrada, which=chaleira.CURRENT):
        with open(os.path.join(self.pasta_do_pedido(which), entrada["before"])) as f:
            return f.read()

    def editar(self, caminho, texto, ferramenta="Edit", sid="s1"):
        """Edit de verdade: PreToolUse, a mudança no disco e o PostToolUse."""
        data = {"session_id": sid, "tool_name": ferramenta, "tool_input": {"file_path": caminho}}
        chaleira.hook("working", dict(data, hook_event_name="PreToolUse"))
        self.escrever(caminho, texto)
        chaleira.hook("working", dict(data, hook_event_name="PostToolUse"))

    def fora_do_git(self, nome="scripts-locais"):
        pasta = os.path.join(self.dir.name, "fora", nome)
        os.makedirs(pasta)
        return pasta

    def test_edit_guarda_o_antes_so_na_primeira_mudanca_do_pedido(self):
        arquivo = os.path.join(self.fora_do_git(), "script.groovy")
        self.escrever(arquivo, "versão 1\n")
        self.editar(arquivo, "versão 2\n")
        self.editar(arquivo, "versão 3\n")
        entrada = self.manifesto()[arquivo]
        self.assertEqual(entrada["kind"], chaleira.MODIFIED)
        self.assertEqual(self.copia(entrada), "versão 1\n")
        self.assertEqual(self.estado()["files"], [arquivo])

    def test_write_de_arquivo_novo_fica_como_criado_sem_copia(self):
        arquivo = os.path.join(self.fora_do_git(), "novo.groovy")
        self.editar(arquivo, "novo\n", ferramenta="Write")
        self.assertEqual(self.manifesto()[arquivo], {"kind": chaleira.CREATED})

    def test_pre_do_edit_nao_poe_o_arquivo_na_lista(self):
        arquivo = os.path.join(self.fora_do_git(), "a.txt")
        self.escrever(arquivo, "a\n")
        chaleira.hook("working", {"session_id": "s1", "hook_event_name": "PreToolUse",
                                  "tool_name": "Edit", "tool_input": {"file_path": arquivo}})
        self.assertNotIn("files", self.estado())  # o Edit ainda não rodou (pode até falhar)
        self.assertIn(arquivo, self.manifesto())

    def test_arquivo_grande_entra_sem_copia(self):
        arquivo = os.path.join(self.fora_do_git(), "grande.log")
        self.escrever(arquivo, "x" * 100)
        with mock.patch.object(chaleira, "MAX_SNAPSHOT", 10):
            self.editar(arquivo, "y" * 100)
        self.assertEqual(self.manifesto()[arquivo], {"kind": chaleira.MODIFIED})

    def test_pasta_do_antes_e_so_do_usuario(self):
        arquivo = os.path.join(self.fora_do_git(), "a.txt")
        self.escrever(arquivo, "a\n")
        self.editar(arquivo, "b\n")
        modo = os.stat(os.path.join(self.dir.name, chaleira.REQUESTS_SUBDIR)).st_mode & 0o777
        self.assertEqual(modo, 0o700)

    def test_pedido_novo_com_mudanca_vira_o_anterior(self):
        arquivo = os.path.join(self.fora_do_git(), "a.txt")
        self.escrever(arquivo, "a\n")
        chaleira.hook("working", {"session_id": "s1", "prompt": "muda o a"})
        self.editar(arquivo, "b\n")
        chaleira.hook("working", {"session_id": "s1", "prompt": "agora outra coisa"})
        self.assertEqual(self.copia(self.manifesto(chaleira.PREVIOUS)[arquivo], chaleira.PREVIOUS), "a\n")
        self.assertFalse(os.path.exists(self.pasta_do_pedido()))

    def test_pedido_sem_mudanca_mantem_o_anterior(self):
        arquivo = os.path.join(self.fora_do_git(), "a.txt")
        self.escrever(arquivo, "a\n")
        chaleira.hook("working", {"session_id": "s1", "prompt": "muda o a"})
        self.editar(arquivo, "b\n")
        chaleira.hook("working", {"session_id": "s1", "prompt": "gera a descrição do PR"})
        chaleira.hook("working", {"session_id": "s1", "prompt": "e o título?"})
        self.assertIn(arquivo, self.manifesto(chaleira.PREVIOUS))

    def test_pedido_que_so_tentou_mudar_nao_vira_o_anterior(self):
        """O Edit falhou: o PreToolUse guardou o antes, mas o arquivo não entrou em files."""
        a = os.path.join(self.fora_do_git(), "a.txt")
        b = os.path.join(os.path.dirname(a), "b.txt")
        self.escrever(a, "a\n")
        self.escrever(b, "b\n")
        chaleira.hook("working", {"session_id": "s1", "prompt": "muda o a"})
        self.editar(a, "a2\n")
        chaleira.hook("working", {"session_id": "s1", "prompt": "muda o b"})
        chaleira.hook("working", {"session_id": "s1", "hook_event_name": "PreToolUse",
                                  "tool_name": "Edit", "tool_input": {"file_path": b}})
        chaleira.hook("working", {"session_id": "s1", "prompt": "deixa pra lá"})
        self.assertEqual(list(self.manifesto(chaleira.PREVIOUS)), [a])

    def test_lembrete_do_sistema_nao_comeca_pedido_novo(self):
        arquivo = os.path.join(self.fora_do_git(), "a.txt")
        self.escrever(arquivo, "a\n")
        self.editar(arquivo, "b\n")
        chaleira.hook("working", {"session_id": "s1", "prompt": "<system-reminder>x</system-reminder>"})
        self.assertIn(arquivo, self.manifesto())

    def test_end_apaga_o_antes(self):
        arquivo = os.path.join(self.fora_do_git(), "a.txt")
        self.escrever(arquivo, "a\n")
        self.editar(arquivo, "b\n")
        chaleira.hook("end", {"session_id": "s1"})
        self.assertFalse(os.path.exists(os.path.join(self.dir.name, chaleira.REQUESTS_SUBDIR, "s1")))

    def test_sessoes_tem_o_antes_separado(self):
        arquivo = os.path.join(self.fora_do_git(), "a.txt")
        self.escrever(arquivo, "a\n")
        self.editar(arquivo, "b\n", sid="s1")
        self.editar(arquivo, "c\n", sid="s2")
        self.assertEqual(self.copia(self.manifesto(sid="s1")[arquivo]), "a\n")
        with open(os.path.join(self.pasta_do_pedido(sid="s2"), self.manifesto(sid="s2")[arquivo]["before"])) as f:
            self.assertEqual(f.read(), "b\n")

    # ---- comandos do Bash fora do git ----

    def comando(self, comando, mudanca, cwd=None, uso="toolu_1"):
        """PreToolUse, a mudança (uma função) e o PostToolUse de um comando."""
        self.bash(comando, evento="PreToolUse", cwd=cwd, uso=uso)
        mudanca()
        self.bash(comando, cwd=cwd, uso=uso)

    def test_comando_que_muda_arquivo_citado_fora_do_git(self):
        arquivo = os.path.join(self.fora_do_git(), "script.groovy")
        self.escrever(arquivo, "antigo\n", antigo=True)
        self.comando(f"sed -i s/antigo/novo/ {arquivo}", lambda: self.escrever(arquivo, "novo\n"))
        self.assertEqual(self.estado()["files"], [arquivo])
        entrada = self.manifesto()[arquivo]
        self.assertEqual(entrada["kind"], chaleira.MODIFIED)
        self.assertEqual(self.copia(entrada), "antigo\n")

    def test_comando_que_cria_arquivo_citado_fora_do_git(self):
        arquivo = os.path.join(self.fora_do_git(), "script.groovy.bkp")
        self.comando(f"cp /tmp/x {arquivo}", lambda: self.escrever(arquivo, "cópia\n"))
        self.assertEqual(self.estado()["files"], [arquivo])
        self.assertEqual(self.manifesto()[arquivo], {"kind": chaleira.CREATED})

    def test_comando_que_cria_arquivo_numa_pasta_citada(self):
        pasta = self.fora_do_git()
        self.escrever(os.path.join(pasta, "velho.txt"), "velho\n", antigo=True)
        novo = os.path.join(pasta, "relatorio.txt")
        self.comando(f"cd {pasta} && ./gera.sh", lambda: self.escrever(novo, "r\n"))
        self.assertEqual(self.estado()["files"], [novo])
        self.assertEqual(self.manifesto()[novo], {"kind": chaleira.CREATED})

    def test_comando_que_muda_arquivo_na_pasta_do_comando_entra_sem_copia(self):
        pasta = self.fora_do_git()
        arquivo = os.path.join(pasta, "dados.csv")
        self.escrever(arquivo, "a\n", antigo=True)
        self.comando("./atualiza.sh", lambda: self.escrever(arquivo, "b\n"), cwd=pasta)
        self.assertEqual(self.estado()["files"], [arquivo])
        self.assertEqual(self.manifesto()[arquivo], {"kind": chaleira.MODIFIED})

    def test_comando_que_nao_muda_nada_nao_poe_arquivo_na_lista(self):
        arquivo = os.path.join(self.fora_do_git(), "script.groovy")
        self.escrever(arquivo, "x\n", antigo=True)
        self.comando(f"cat {arquivo}", lambda: None)
        self.assertNotIn("files", self.estado())

    def test_dev_null_nao_e_vigiado(self):
        self.assertEqual(chaleira.watched_files({"tool_name": "Bash",
                                                 "tool_input": {"command": "ls > /dev/null"}}), [])

    def test_lista_das_pastas_some_depois_do_comando(self):
        pasta = self.fora_do_git()
        self.comando(f"ls {pasta}", lambda: None)
        comandos = os.path.join(self.pasta_do_pedido(), chaleira.COMMANDS_SUBDIR)
        self.assertEqual(os.listdir(comandos), [])

    def test_pastas_dentro_do_git_ficam_com_o_git_status(self):
        repo = self.repositorio("meu-projeto")
        self.assertEqual(chaleira.watched_dirs({"tool_name": "Bash", "cwd": repo,
                                                "tool_input": {"command": f"ls {repo}/src"}}), [])


class CopiaTest(unittest.TestCase):
    """chaleira.cabe_na_copia: o arquivo ganha a cópia do antes?"""

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()

    def tearDown(self):
        self.dir.cleanup()

    def arquivo(self, tamanho):
        caminho = os.path.join(self.dir.name, f"arquivo-{tamanho}")
        with open(caminho, "w") as f:
            f.write("x" * tamanho)
        return caminho

    def test_arquivo_pequeno_cabe(self):
        self.assertTrue(chaleira.cabe_na_copia(self.arquivo(5), 10))

    def test_arquivo_do_tamanho_do_limite_cabe(self):
        self.assertTrue(chaleira.cabe_na_copia(self.arquivo(10), 10))

    def test_arquivo_vazio_cabe(self):
        self.assertTrue(chaleira.cabe_na_copia(self.arquivo(0), 10))

    def test_arquivo_maior_que_o_limite_nao_cabe(self):
        self.assertFalse(chaleira.cabe_na_copia(self.arquivo(11), 10))

    def test_pasta_nao_cabe(self):
        self.assertFalse(chaleira.cabe_na_copia(self.dir.name, 10))

    def test_arquivo_que_nao_existe_nao_cabe(self):
        self.assertFalse(chaleira.cabe_na_copia(os.path.join(self.dir.name, "nada"), 10))

    def test_dev_null_nao_cabe(self):
        self.assertFalse(chaleira.cabe_na_copia("/dev/null", 10))


class PastaTest(unittest.TestCase):
    """chaleira.novos_ou_mudados: o que um comando criou ou mudou numa pasta."""

    def test_arquivo_criado_entra(self):
        self.assertEqual(chaleira.novos_ou_mudados({}, {"novo.txt": 50.0}, 100.0), ["novo.txt"])

    def test_arquivo_mudado_depois_do_inicio_entra(self):
        self.assertEqual(chaleira.novos_ou_mudados({"a.txt": 10.0}, {"a.txt": 150.0}, 100.0), ["a.txt"])

    def test_arquivo_mudado_bem_no_inicio_entra(self):
        self.assertEqual(chaleira.novos_ou_mudados({"a.txt": 10.0}, {"a.txt": 100.0}, 100.0), ["a.txt"])

    def test_arquivo_sem_mudanca_nao_entra(self):
        self.assertEqual(chaleira.novos_ou_mudados({"a.txt": 10.0}, {"a.txt": 10.0}, 100.0), [])

    def test_arquivo_apagado_nao_entra(self):
        self.assertEqual(chaleira.novos_ou_mudados({"a.txt": 10.0}, {}, 100.0), [])

    def test_volta_em_ordem_alfabetica(self):
        depois = {"c.txt": 150.0, "a.txt": 150.0, "b.txt": 10.0}
        self.assertEqual(chaleira.novos_ou_mudados({"b.txt": 10.0, "c.txt": 10.0}, depois, 100.0),
                         ["a.txt", "c.txt"])

    def test_pastas_vazias(self):
        self.assertEqual(chaleira.novos_ou_mudados({}, {}, 100.0), [])


class ProcessoTest(unittest.TestCase):
    """chaleira.py: achar o processo do Claude subindo por um /proc falso."""

    def setUp(self):
        self.proc = tempfile.TemporaryDirectory()
        self.patch = mock.patch.object(chaleira, "PROC", self.proc.name)
        self.patch.start()

    def tearDown(self):
        self.patch.stop()
        self.proc.cleanup()

    def processo(self, pid, ppid, argv, start=1000, nome="x"):
        d = os.path.join(self.proc.name, str(pid))
        os.makedirs(d)
        with open(os.path.join(d, "cmdline"), "wb") as f:
            f.write(b"\0".join(a.encode() for a in argv) + b"\0")
        with open(os.path.join(d, "stat"), "w") as f:
            # campos depois do ")": estado, ppid, 17 campos, starttime (o 22º do arquivo)
            f.write(f"{pid} ({nome}) S {ppid} " + "0 " * 17 + f"{start} 0 0\n")

    def test_acha_o_claude_no_terminal(self):
        # hook (pai: sh) → sh → claude → fish (aba do terminal) → idea
        self.processo(50, 40, ["/bin/sh", "-c", "python3 chaleira.py hook working"])
        self.processo(40, 30, ["claude"], start=777)
        self.processo(30, 20, ["/usr/bin/fish"])
        self.processo(20, 1, ["/snap/intellij-idea-ultimate/860/bin/idea"])
        with mock.patch.object(chaleira.os, "getppid", return_value=50):
            self.assertEqual(chaleira.claude_process(), (40, 777, 30))

    def test_acha_o_binario_da_extensao_do_vscode(self):
        self.processo(40, 30, ["/home/x/.vscode/extensions/anthropic.claude-code-2.1.333-linux-x64/"
                               "resources/native-binary/claude", "--output-format", "stream-json"])
        with mock.patch.object(chaleira.os, "getppid", return_value=40):
            self.assertEqual(chaleira.claude_process()[0], 40)

    def test_acha_o_claude_instalado_pelo_npm(self):
        self.processo(40, 30, ["node", "/usr/lib/node_modules/@anthropic-ai/claude-code/cli.js"])
        with mock.patch.object(chaleira.os, "getppid", return_value=40):
            self.assertEqual(chaleira.claude_process()[0], 40)

    def test_nome_com_espaco_e_parenteses_nao_confunde_o_stat(self):
        self.processo(40, 30, ["claude"], start=555, nome="meu (processo) estranho")
        with mock.patch.object(chaleira.os, "getppid", return_value=40):
            self.assertEqual(chaleira.claude_process(), (40, 555, 30))

    def test_pasta_chamada_claude_nos_argumentos_nao_engana(self):
        self.processo(40, 1, ["/usr/bin/fish", "/home/x/claude"])
        with mock.patch.object(chaleira.os, "getppid", return_value=40):
            self.assertIsNone(chaleira.claude_process())

    def test_sem_claude_na_arvore_devolve_none(self):
        self.processo(40, 30, ["/bin/sh"])
        self.processo(30, 1, ["/usr/bin/fish"])
        with mock.patch.object(chaleira.os, "getppid", return_value=40):
            self.assertIsNone(chaleira.claude_process())

    def test_ide_pela_arvore_continua_funcionando(self):
        self.processo(40, 30, ["claude", "--session-id", "abc"])
        self.processo(30, 1, ["/snap/intellij-idea-ultimate/860/bin/idea"])
        with mock.patch.object(chaleira.os, "getppid", return_value=40):
            self.assertEqual(chaleira.ide_from_process_tree(), "intellij")


class TextoTest(unittest.TestCase):

    def test_clean_prompt_tira_linhas_de_imagem(self):
        self.assertEqual(chaleira.clean_prompt("olha isso\n[Image #1]\nShow"), "olha isso")

    def test_so_imagem_nao_e_pedido(self):
        self.assertFalse(chaleira.is_real_prompt("[Image #2]"))
        self.assertTrue(chaleira.is_real_prompt("arruma o bug"))

    def test_short_tira_markdown_e_corta(self):
        self.assertEqual(chaleira.short("**negrito** e `código`", 50), "negrito e código")
        self.assertEqual(chaleira.short("a" * 10, 5), "aaaa…")


if __name__ == "__main__":
    unittest.main()
