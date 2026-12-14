# Chaleira

[English](README.md) | **Português**

[![testes](https://github.com/xXLuizXx/chaleira/actions/workflows/testes.yml/badge.svg)](https://github.com/xXLuizXx/chaleira/actions/workflows/testes.yml)
[![Licença: MIT](https://img.shields.io/badge/licença-MIT-blue)](LICENSE)
[![feito por LuizFernandoDev](https://img.shields.io/badge/feito%20por-LuizFernandoDev-D97757)](https://github.com/xXLuizXx)

Uma chaleira flutuante na tela que mostra o que suas sessões do **Claude Code** estão fazendo. Ela solta vapor enquanto o agente trabalha, **apita quando ele termina** e balança quando ele está esperando você. Assim você sabe que pode voltar sem ficar olhando o terminal.

Ela fica sempre por cima das outras janelas, e você arrasta com o mouse para qualquer lugar da tela, inclusive para outro monitor.

Para Linux com GNOME. Projeto independente, sem ligação com a Anthropic.

<p align="center"><img src="docs/imagens/chaleira-animada.png" alt="A Chaleira soltando vapor enquanto o agente trabalha e depois apitando, com um selo verde, quando ele termina" width="138"></p>

## O que ela mostra

| Estado | Chaleira |
|---|---|
| Pronto | Fria, sem vapor, piscando de vez em quando |
| Trabalhando | Vapor saindo do bico e tampa batendo |
| Terminou | Apita (com som) e mostra um selo verde ✓ |
| Esperando você | Balança, com um balão de "?" |

Com várias sessões abertas, ela mostra a mais urgente: **esperando > trabalhando > terminou > pronto**.

- **Clique** na chaleira: abre um painel com todas as sessões (o primeiro pedido, a pasta, o estado e há quanto tempo mudou).
- **Clique numa sessão do painel**: traz para a frente a janela do IntelliJ ou do VS Code onde ela roda. Se a sessão for do painel de chat da extensão do VS Code, vai direto para a aba dela.
- **± Diff** e **± Diff anterior**: embaixo de cada sessão que mexeu em arquivos. Abrem o que ela mudou no último pedido e no pedido anterior, com busca por Ctrl+F (veja abaixo).
- **Arraste** com o mouse para qualquer lugar da tela, ou para outro monitor, se você usa mais de um. Ela lembra onde ficou e volta para lá na próxima vez. Se esse monitor for desconectado, ela reaparece na tela principal.
- **Clique direito**: menu com "Sempre por cima", "Som ao terminar", tamanho, uma demonstração dos estados, esconder e encerrar.

<p align="center"><img src="docs/imagens/painel.png" alt="Painel da Chaleira com três sessões: uma esperando você, uma trabalhando e uma que terminou, com o botão Ver diff" width="366"></p>

## Ver o que a sessão mudou

Clique em **± Diff** no painel. Junto da chaleira, abre a lista dos arquivos que a sessão mudou **no seu último pedido** e o diff de cada um desde o último commit:

- cores por linguagem (Java, Python, JavaScript, JSON, shell, XML, YAML, Markdown e muitas outras), numeração das linhas e contagem `+N −M`;
- o arquivo inteiro, com setinhas na margem para abrir e recolher classes, métodos e outros blocos, como nos IDEs: os blocos com mudança abrem abertos e os sem mudança, recolhidos (em linguagens sem blocos, como texto e Markdown, os trechos sem mudança viram "⋯ N linhas sem mudança");
- o texto se seleciona com o mouse e se copia com Ctrl+C ou pelo clique direito;
- **Ctrl+F** busca no arquivo aberto, inclusive dentro dos blocos recolhidos, que abrem sozinhos ao chegar na ocorrência; Enter (ou F3) vai para a próxima, Shift+Enter para a anterior e Esc fecha a busca;
- a cada pedido novo, a lista começa do zero: depois de pedir uma mudança num service e depois outra num controller, o topo mostra só o controller;
- arquivos já commitados não aparecem; anotações `.md` ficam recolhidas no fim da lista (clique em "▸ .md" para ver);
- a lista mostra o que a sessão mudou, editando ou por comandos (por exemplo `git apply mudanca.diff`, `cp` ou `sed -i`): conta o arquivo que mudou enquanto o comando dela rodava;
- embaixo, cada repositório onde a sessão mexeu (neste pedido ou antes) ganha um grupo recolhido com o nome dele ("▸ meu-projeto"), com tudo o que está pendente ali, inclusive o que você editou à mão ou outra sessão mudou; os repositórios do último pedido vêm primeiro;
- **± Diff anterior** abre a mesma janela com os arquivos do pedido anterior que mudou algo (por exemplo, depois de um pedido que só gerou a descrição de um PR). Ela só aparece a partir do segundo pedido que muda arquivos. Se o que esse pedido mudou já foi commitado, a lista fica vazia, porque o diff é sempre contra o último commit;
- se o último pedido não mudou arquivos, o painel avisa "nada mudou neste pedido" e a pílula "± Diff" fica apagada, sem clique;
- texto maior ou menor com A− e A+ (ou Ctrl + roda do mouse); a janela arrasta pelo cabeçalho e maximiza no ⤢;
- um arquivo fora de um repositório git aparece inteiro.

Precisa do `git`. Fecha no ✕, com Esc ou clicando fora.

<p align="center"><img src="docs/imagens/diff.png" alt="Janela de diff da Chaleira mostrando as mudanças num arquivo Java, com cores por linguagem, numeração das linhas, os métodos sem mudança recolhidos e, ao lado, os arquivos mudados no último pedido e o grupo do repositório" width="800"></p>

## Requisitos

- Linux com **GNOME**. Testado no Ubuntu 24.04 (GNOME 46, Wayland).
- **Claude Code**.
- **python3**, usado pelo hook que avisa a Chaleira.
- Para o clique que leva até a sessão: **GNOME 45 ou mais novo** e o IntelliJ ou o VS Code.

Não precisa de Java instalado: o app já vem com o Java embutido.

## Instalação

1. Na página de **Releases**, em **Assets**, baixe o `chaleira-<versão>-linux-x64.tar.gz`. Não baixe o "Source code": ele é o código-fonte e precisa de JDK e Maven para compilar.
2. Extraia e rode o instalador, de um terminal:
   ```bash
   tar -xzf chaleira-*-linux-x64.tar.gz
   cd chaleira
   ./instalar.sh
   ```
3. Reabra as sessões do Claude Code que já estavam abertas. Só as sessões novas avisam a Chaleira.

**Para atualizar**, baixe o `.tar.gz` da versão nova e rode o `./instalar.sh` de novo: ele encerra a Chaleira aberta e põe a nova no lugar. Só é preciso reabrir as sessões quando a descrição da versão avisar que o hook mudou.

O instalador **pergunta antes** de mexer no `~/.claude/settings.json` e antes de instalar a extensão do GNOME. Ele instala:

| Onde | O quê |
|---|---|
| `~/.local/share/chaleira/` | O app e o hook |
| `~/.claude/settings.json` | Os hooks do Claude Code. Os seus outros ajustes ficam como estão, e um backup vai para `settings.json.chaleira-bak` |
| `~/.config/autostart/chaleira.desktop` | Abre escondida no login e aparece quando um IDE abre |
| `~/.local/share/applications/chaleira.desktop` | A entrada "Chaleira" no menu de apps |
| `~/.local/share/gnome-shell/extensions/chaleira-focus@chaleira/` | Uma extensão pequena que traz a janela do IDE para a frente |

No Wayland, a extensão só passa a valer depois de **sair e entrar de novo na sessão**. Sem ela, o resto funciona normalmente.

## Como funciona

```
sessão do Claude Code
   │  hooks: UserPromptSubmit, PreToolUse, PostToolUse, PostToolUseFailure, Stop, Notification, SessionEnd
   ▼
hooks/chaleira.py  ──grava──▶  ~/.claude/chaleira-state/<session_id>   (um JSON por sessão)
                                         │  lido a cada 500 ms
                                         ▼
                                     Chaleira
```

Tudo fica no seu computador. O arquivo de cada sessão guarda o estado, a pasta, o IDE, o primeiro e o último pedido, a lista dos arquivos que ela mudou no último pedido e no anterior e os repositórios git em que ela mexeu, para mostrar no painel. Ele também guarda o número do processo do Claude Code, para a Chaleira saber se a sessão ainda existe. O arquivo é apagado quando a sessão termina.

**Por que uma extensão do GNOME?** No Wayland, um programa não pode trazer para a frente a janela de outro. Só código dentro do próprio GNOME pode. A extensão faz só isso.

## Limitações

- Só Claude Code e só Linux com GNOME, por enquanto.
- Para sessões no terminal (do IntelliJ ou do VS Code) e no IntelliJ em geral, o clique leva à **janela** do projeto, não à aba exata do terminal. Só as sessões do chat da extensão do VS Code vão direto para a aba.
- Se uma sessão for encerrada à força (IDE ou terminal fechado, computador desligado), o Claude Code não avisa a Chaleira. Ela percebe sozinha que o processo da sessão sumiu e a tira do painel em até meio segundo.

## O que vem por aí

Ideias para as próximas versões, sem data. Quer alguma delas, ou tem outra? Comente ou dê 👍 nas [issues com o rótulo "ideia"](https://github.com/xXLuizXx/chaleira/issues?q=label%3Aideia).

- **Ver o que cada sessão está fazendo** pelo painel: o comando que está rodando, o arquivo que está editando e as últimas mensagens.
- **Responder ao agente pela chaleira:** quando ele tiver uma dúvida, você responde ali mesmo, sem abrir o IDE nem o terminal.

## Desinstalar

1. Encerre a Chaleira: clique direito → Encerrar.
2. Apague `~/.local/share/chaleira/`, `~/.config/autostart/chaleira.desktop`, `~/.local/share/applications/chaleira.desktop` e, se instalou, `~/.local/share/gnome-shell/extensions/chaleira-focus@chaleira/`.
3. No `~/.claude/settings.json`, remova os hooks que chamam o `chaleira.py`, ou restaure o `settings.json.chaleira-bak`.

## Compilar a partir do código

Precisa de um **JDK 25 ou mais novo** (com o `jpackage`) e do **Maven**.

```bash
./construir.sh   # compila, testa e gera target/pacote/chaleira/ e o .tar.gz
./instalar.sh    # dentro do repositório, chama o construir.sh e instala
```

Para rodar os testes:

```bash
mvn -s .mvn/settings.xml test               # app (Java); o -s ignora o ~/.m2/settings.xml de quem compila
python3 -m unittest discover -s hooks -v    # hooks (Python); não mexe no seu ~/.claude
```

Os dois rodam sozinhos no GitHub a cada push (selo "testes" no topo).

Para ver os estados sem sessões reais, rode `chaleira.App` e use clique direito → Demonstração.

As decisões, os testes feitos e as pendências ficam em [`docs/desenvolvimento.md`](docs/desenvolvimento.md).

## Licença

[MIT](LICENSE) © 2026 [LuízFernandoDev](https://github.com/xXLuizXx). Você pode usar, modificar e redistribuir à vontade, desde que mantenha o aviso de copyright. As bibliotecas embutidas no app (RSyntaxTextArea e Jackson) têm os avisos delas em [`THIRD-PARTY-NOTICES.txt`](THIRD-PARTY-NOTICES.txt).
