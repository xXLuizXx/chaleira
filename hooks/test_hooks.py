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

    def test_end_apaga_o_arquivo(self):
        chaleira.hook("working", {"session_id": "s1"})
        chaleira.hook("end", {"session_id": "s1"})
        self.assertEqual(os.listdir(self.dir.name), [])

    def test_end_sem_arquivo_nao_falha(self):
        chaleira.hook("end", {"session_id": "nunca-existiu"})

    def test_ignora_lembretes_do_sistema_como_pedido(self):
        chaleira.hook("working", {"session_id": "s1", "prompt": "<system-reminder>x</system-reminder>"})
        self.assertNotIn("first", self.estado())

    def test_session_id_nao_escapa_da_pasta(self):
        self.assertEqual(chaleira.state_file("../../etc/passwd"),
                         os.path.join(self.dir.name, "etcpasswd"))
        self.assertEqual(chaleira.state_file(""), os.path.join(self.dir.name, "default"))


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
