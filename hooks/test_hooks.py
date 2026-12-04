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

    def test_settings_vazio_ganha_os_cinco_hooks(self):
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
        self.assertEqual(comandos(novo, "PreToolUse"), ["checa.sh"])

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

    def test_done_e_pedido_novo_mantem_a_lista(self):
        self.editou("Edit", "/tmp/a.txt")
        chaleira.hook("done", {"session_id": "s1"})
        chaleira.hook("working", {"session_id": "s1", "prompt": "outra coisa"})
        self.assertEqual(self.estado()["files"], ["/tmp/a.txt"])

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
