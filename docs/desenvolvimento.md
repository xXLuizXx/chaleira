# Diário de desenvolvimento da Chaleira

Este é o diário do projeto: decisões, testes feitos, pendências e o que deu errado no caminho. Para usar a Chaleira, veja o [README](../README.md).

O projeto começou como **clawd-pet**, com o mascote **Faísca**, e foi renomeado para **Chaleira** em 28/11 (ver "Nome novo" abaixo). Algumas seções ainda usam os nomes antigos (`clawd.py`, `clawd-state`, `clawd-pet`): elas registram como era na época.

O **Faísca** é um mascote flutuante. Ele fica sempre por cima dos outros apps, você arrasta para onde quiser, e ele mostra o estado das sessões do **Claude Code**: trabalhando, terminou ou esperando você. O objetivo é saber que um agente terminou sem precisar ficar olhando o terminal.

Projeto pessoal em Java 17+ com Maven, desenvolvido no IntelliJ.

## Como funciona

```
sessão do Claude Code
   │  (hooks configurados em ~/.claude/settings.json)
   ▼
~/.claude/clawd.py hook <working|done|waiting|end>
   │  grava 1 arquivo JSON por sessão
   ▼
~/.claude/clawd-state/<session_id>
   │  lido a cada 500 ms
   ▼
clawd-pet (este projeto) → StateReader → Faísca muda de estado
```

### Hooks (já configurados, fora deste repositório)

| Evento do Claude Code | Comando | Estado gravado |
|---|---|---|
| `UserPromptSubmit`, `PostToolUse` | `clawd.py hook working` | `working` |
| `Stop` | `clawd.py hook done` | `done` |
| `Notification` | `clawd.py hook waiting` | `waiting` |
| `SessionEnd` | `clawd.py hook end` | apaga o arquivo |

O `~/.claude/clawd.py` também alimenta a status line do terminal, com um rostinho ASCII. As notificações do sistema (`notify-send`) e o som (`pw-play`) foram removidos em 28/11, porque agora o Faísca faz esse papel.

### Formato do arquivo de estado

O nome do arquivo é o `session_id`. O conteúdo é JSON:

```json
{"state": "working", "first": "primeiro pedido da sessão", "last": "último pedido", "cwd": "/home/x/meu-projeto/src", "project_dir": "/home/x/meu-projeto", "ide": "vscode", "chat": true, "pid": 1234, "pid_start": 987654, "parent_pid": 1200, "files": ["/home/x/meu-projeto/src/App.java"]}
```

O `pid` (desde 02/12) é o processo do Claude Code que chamou o hook, achado subindo a árvore de processos. O `pid_start` é o `starttime` dele em `/proc/<pid>/stat` e protege contra um número de processo reaproveitado. O `parent_pid` é o shell da aba do terminal, guardado para um dia focar a aba certa. Os três são regravados a cada evento, porque um `claude --resume` continua a mesma sessão em outro processo.

O `files` (desde 04/12) lista os arquivos que a sessão editou (`Write`, `Edit`, `MultiEdit`, `NotebookEdit`), em caminhos absolutos, sem repetir, o mais recente por último, até 20. O hook grava com uma trava e troca o arquivo de uma vez; a trava e o temporário ficam na subpasta `.escrita/`, que o app ignora.

Qualquer campo pode faltar, inclusive em arquivos antigos. O `cwd` segue os `cd` do Claude. O `project_dir` (desde 01/12) vem da variável `CLAUDE_PROJECT_DIR`, é a pasta onde a sessão começou e não muda. O `chat: true` (desde 01/12) só aparece nas sessões do painel de chat da extensão do VS Code (`CLAUDE_CODE_ENTRYPOINT=claude-vscode`). O `ide` vem do ambiente onde o Claude roda: `TERMINAL_EMULATOR=JetBrains-JediTerm` vira `intellij`; `TERM_PROGRAM=vscode` (terminal integrado) ou `CLAUDE_CODE_ENTRYPOINT=claude-vscode` (extensão do VS Code, painel de chat) vira `vscode`. Sem nenhuma dessas variáveis (ex.: plugin ou chat do IntelliJ), o hook sobe a árvore de processos em `/proc` e procura o executável do IntelliJ ou do VS Code. Num terminal comum, o campo não é gravado.

## Estrutura

Pacotes em `src/main/java/chaleira/`, um por assunto. Os testes ficam no mesmo pacote da classe testada.

| Pacote | Classe | Papel | Autor |
|---|---|---|---|
| `chaleira` | `App` | `main`: instância única, monta as peças e liga o `Atualizador` e o `IdeWatcher`. Só isso | Claude |
| `chaleira` | `Atualizador` | A cada 500 ms chama o `StateReader` e distribui: estado do mascote, painel, balão e apito | Claude |
| `sessao` | `PetState` | Enum `IDLE < DONE < WORKING < WAITING`, com prioridade e rótulo | Claude |
| `sessao` | `SessionInfo` | Record com uma sessão lida do disco | Claude |
| `sessao` | **`StateReader`** | **`readAll()` lê os arquivos e apaga os das sessões mortas; `effectiveState()` aplica as expirações a uma sessão; `aggregate()` escolhe o estado mostrado** | **usuário (a primeira versão foi escrita pelo Claude, a pedido; a leitura de `project_dir` e `chat` foi escrita pelo usuário em 01/12; a limpeza das sessões mortas foi escrita pelo Claude, a pedido, em 02/12; a leitura de `files` também, a pedido, em 04/12)** |
| `sessao` (teste) | `StateReaderTest` | Especificação do `StateReader` (TDD) | Claude |
| `mascote` | `Chaleira` | Desenho e animação da chaleira, num espaço de 120×120 escalado para o tamanho da janela. Também desenha o ícone do app | Claude |
| `mascote` | `PetWindow` | Janela Swing transparente (sem transparência por pixel, a chaleira ganha um disco de fundo), sem borda, `alwaysOnTop` e arrastável. Lembra tamanho e posição em `java.util.prefs` (nó fixo `chaleira`). Monta o menu do clique direito | Claude |
| `mascote` | `PetMenu` | Menu do clique direito no visual do painel (escuro, arredondado). É um `JPopupMenu` com itens próprios: interruptores (Sempre por cima, Som ao terminar), chips no lugar dos submenus (Tamanho, Demonstração), Esconder e Encerrar | Claude |
| `mascote` | `Icone` | `main` usado pelo `construir.sh` para gravar o PNG do ícone | Claude |
| `painel` | `SessionsPanel` | Painel que abre ao clicar no mascote: uma linha por sessão (projeto, estado, há quanto tempo, último pedido) e, se a sessão editou arquivos, a pílula "Ver diff" com os nomes deles, que abre a `DiffWindow` | Claude |
| `aviso` | `Apito` | Som de chaleira apitando, sintetizado na hora (`javax.sound.sampled`, sem arquivo de áudio). Liga/desliga pelo menu, lembrado em `java.util.prefs` (chave `sound`) | Claude |
| `aviso` | `DetectorDeTermino` | Diz quando apitar: compara o estado de cada sessão com a leitura anterior e avisa se alguma passou para DONE | Claude |
| `aviso` | `Resumo` | Texto do balão ao passar o mouse (só a contagem) | Claude |
| `diff` | `GitDiff` | Diff de um arquivo editado pela sessão: roda o `git diff HEAD` (ou `--no-index` para arquivo novo) na pasta do arquivo, com tempo limite e saída cortada em 512 KB | Claude |
| `diff` | `DiffLines` | Quebra a saída do git em linhas para desenhar (tipo, número antigo e novo, texto) e conta +/−; tira os cabeçalhos do git | Claude |
| `diff` | `DiffView` | Componente que desenha o diff: numeração antiga e nova, fundo verde/vermelho na linha inteira, quebra de linha na coluna 120 (de preferência num espaço; a continuação leva ↪ no lugar do número; janela mais estreita rola na horizontal; desligada com a janela maximizada) e tamanho de fonte ajustável. Desenha só as linhas visíveis | Claude |
| `diff` | `DiffWindow` | Popup da chaleira (`JDialog` filho do mascote, sem barra de título nem ícone próprio na dock, cantos arredondados, aberto perto dele; arrasta pelo cabeçalho, maximiza no ⤢ ou com dois cliques; fecha no ✕, com Esc ou ao clicar fora): à esquerda os arquivos editados pela sessão, com +N −M; à direita um cabeçalho (nome, pasta, selo NOVO/MODIFICADO/APAGADO/SEM MUDANÇAS, contagem, Atualizar) e a `DiffView`. Um popup por vez; o git roda para todos os arquivos fora da thread do Swing | Claude |
| `ui` | `Pill` | Rótulo com fundo arredondado: selo ou botão plano com hover. Usado no painel ("Ver diff") e na janela de diff | Claude |
| `diff` | `Syntax` | Cores por linguagem: usa só o tokenizador da RSyntaxTextArea e agrupa os tokens em poucas categorias (palavra-chave, tipo, texto, comentário…). Leva à parte o estado da versão antiga e da nova, para comentários de várias linhas | Claude |
| `ui` | `ThinScrollBar` | Barra de rolagem fina: sem setas, trilho arredondado discreto com contorno, alça arredondada com contorno que clareia no hover (o trilho invisível do começo deixava difícil achar a barra). As barras e o scroll ganham o fundo do conteúdo: sem isso ficava atrás o cinza claro padrão do Swing e a alça clara sumia (achado desenhando o scroll numa imagem) | Claude |
| `ui` | `Popups` | Posição dos popups (acima do mascote, alinhado pela direita, dentro da tela dele), usada pelo painel e pela janela de diff | Claude |
| `diff` (teste) | `GitDiffTest`, `DiffLinesTest`, `DiffViewTest`, `SyntaxTest` | O primeiro com um repositório git de verdade numa pasta temporária | Claude |
| `painel` (teste) | `SessionsPanelTest` | Texto da linha de arquivos editados | Claude |
| `ide` | `IdeLauncher` | Clique numa linha do painel: pede à extensão do GNOME (via `gdbus`) para focar a janela do IDE pelo título (da raiz do projeto, `project_dir`). Sessão do chat do VS Code: depois foca a aba pelo link `vscode://anthropic.claude-code/open?session=<id>`. Se a janela não está aberta, chama o launcher (`/snap/bin/intellij-idea-ultimate` ou `/snap/bin/code`) com a pasta do projeto e tenta de novo | Claude |
| `ide` | `IdeWatcher` | A cada 2 s, numa thread própria, percebe um IntelliJ ou VS Code recém-aberto e mostra a Chaleira | Claude |
| `ide` (teste) | `IdeLauncherTest` | Padrões de título do IntelliJ e do VS Code, escape para o `gdbus`, raiz do projeto | Claude |
| `sistema` | `SingleInstance` | Garante uma Chaleira só (porta local 47219) | Claude |
| — | `gnome-extension/chaleira-focus@chaleira/` | Extensão mínima do GNOME (GJS, GNOME 45+). Exporta no D-Bus `org.chaleira.Focus.ActivateByTitle(regex)`, que foca e restaura a janela cujo título casa | Claude |

### O Faísca

Uma chaleira terracota com rostinho. A metáfora é a de uma chaleira de verdade: ela solta vapor enquanto o Claude trabalha e apita quando termina, que é o "pode vir". É um personagem original: não usa o logo nem o mascote oficial da Anthropic.

| Estado | Visual |
|---|---|
| IDLE (Pronto) | Fria, sem vapor, pisca a cada 4 s |
| WORKING | Vapor saindo do bico, tampa batendo, olhar para baixo |
| DONE | Apita (tracinhos laranja no bico) por 4 s e depois solta um vapor calmo; olhar de "missão cumprida", sorriso de lado, selo verde ✓ |
| WAITING | Balança apoiada na base, fiozinho de vapor, olhos arregalados, balão com "?" |

Com várias sessões abertas, a chaleira mostra o estado mais urgente: **WAITING > WORKING > DONE > IDLE**. **Clicar nela abre um painel** com todas as sessões, a mais urgente primeiro. Cada linha tem o primeiro pedido em negrito como título, porque ele diferencia sessões na mesma pasta; embaixo, o projeto (a pasta do `cwd`), o estado e há quanto tempo mudou; e, se for diferente do primeiro, o último pedido em cinza. **Clicar numa linha leva até a janela do IDE** onde a sessão roda (aparece "IntelliJ ›" ou "VS Code ›"). Leva à janela do projeto, não à aba do terminal. Para o IntelliJ, o caminho sobe as pastas do `cwd` até achar um `.idea`, para não abrir uma subpasta como projeto novo. Quem foca a janela é a extensão do GNOME do clawd-pet: no Wayland, o GNOME não deixa um programa de fora focar a janela de outro. Sem a extensão, ou sem achar a janela, o painel reabre com um aviso. O painel fecha com outro clique ou ao perder o foco. Passar o mouse mostra só a contagem.

## Como rodar

- **App:** rodar `chaleira.App` no IntelliJ. Para ver cada estado sem sessões reais: clique direito → Demonstração.
- **Testes:** rodar o `StateReaderTest` e o `IdeLauncherTest` no IntelliJ, ou `mvn -s .mvn/settings.xml test` pelo terminal. Sem o `-s`, o `mvn` usaria o `~/.m2/settings.xml` de quem compila, e um mirror corporativo ali pode dar 401. **Desde 04/12** o `.mvn/maven.config` (`--settings=.mvn/settings.xml`) faz isso sozinho, no terminal e no IntelliJ (opção "Use settings from .mvn/maven.config", ligada por padrão). Motivo: ao recarregar o Maven no IntelliJ depois de entrar a RSyntaxTextArea, deu `Unresolved dependency: jackson-databind`, porque o IntelliJ usava o mirror.
- **Simular uma sessão** sem o Claude Code:
  ```bash
  echo '{"session_id":"teste","cwd":"/tmp/meu-projeto","prompt":"testando"}' | python3 hooks/chaleira.py hook working
  echo '{"session_id":"teste","cwd":"/tmp/meu-projeto"}' | python3 hooks/chaleira.py hook done
  echo '{"session_id":"teste"}' | python3 hooks/chaleira.py hook end
  ```

## Instalação independente (28/11)

O Faísca roda sem o IntelliJ e sem depender de um JDK instalado: o `jpackage` gera um app com o Java embutido.

- **Instalar ou atualizar depois de mudar o código:** `./instalar.sh`. O script:
  1. roda `mvn -s .mvn/settings.xml clean package`. O `.mvn/settings.xml` vazio evita o mirror corporativo do `~/.m2/settings.xml` (401). O `maven-shade-plugin` gera o `target/clawd-pet.jar` com o Jackson dentro.
  2. roda `jpackage --type app-image` com o JDK 25 do IntelliJ, que só é usado no build.
  3. encerra o Faísca em execução e copia o app para `~/.local/share/clawd-pet/app/`.
  4. reescreve `~/.config/autostart/clawd-pet.desktop` (com `--background`) e `~/.local/share/applications/clawd-pet.desktop`.
  5. **pergunta** se pode instalar a extensão do GNOME em `~/.local/share/gnome-shell/extensions/`, e só pergunta se ela for nova ou tiver mudado. Depois ativa a extensão. Se o GNOME ainda não a conhece, deixa marcada em `enabled-extensions` para ativar no próximo login. **No Wayland, uma extensão nova ou atualizada só vale depois de sair e entrar na sessão.**
- **No login** o Faísca sobe escondido (`--background`). **Aparece quando o IntelliJ ou o VS Code abre** (`IdeWatcher`, a cada 2 s). Fechar o IDE não esconde.
- **Menu:** "Esconder até abrir um IDE" esconde; "Encerrar" fecha o programa.
- **Uma instância só** (`SingleInstance`, porta local 47219). O autostart desiste se já houver um Faísca rodando. Abrir pelo menu do GNOME ou pelo IntelliJ fecha o antigo e assume. Para fechar pelo terminal: `echo quit > /dev/tcp/127.0.0.1/47219` (bash).
- **Abrir manualmente:** Super → "clawd-pet".
- **Desligar o autostart:** apagar o `.desktop`, ou desativar em GNOME Tweaks → Aplicativos de inicialização.
- **Restos da versão antiga:** o `~/.local/share/clawd-pet/clawd-pet.jar` e o artifact do IntelliJ (`out/`, `src/main/resources/META-INF/MANIFEST.MF`) não são mais usados.

## Ambiente

- Ubuntu 24.04, **GNOME 46 com Wayland**, dois monitores.
- JDK 25 no IntelliJ. A janela do pet roda pelo **XWayland** (`sun.awt.X11.XToolkit`).
- O **IntelliJ roda nativo no Wayland**: a janela dele não aparece para ferramentas do X. O **VS Code** roda pelo XWayland.
- Já validado: transparência, `alwaysOnTop` (fica por cima de tudo) e arrastar entre monitores.

## Status e próximos passos

**Rumo à v0.1 no GitHub (decidido em 28/11).** Repositório próprio, privado no começo. Fica público, para qualquer um baixar e colaborar, quando a v0.1 estiver pronta. Escopo da v0.1: só **Claude Code + Ubuntu/GNOME**. Os vários estados ao mesmo tempo no ícone e o suporte a outras IAs ficam para depois, como issues.
- [x] **Repositório git próprio** em `clawd-pet/` (branch `main`). Antes, o git era a pasta `~/Documentos` inteira. O `CLAUDE.md` fica fora (`.gitignore`). **Primeiro commit feito em 28/11** (`Primeira versão da Chaleira`, 31 arquivos), depois de limpar o README e decidir o nome. Os commits saem como `LuizFernandoDev` com o e-mail anônimo do GitHub (`git config user.name/user.email`, só neste repositório). **Publicado em 28/11** em `github.com/xXLuizXx/chaleira` (privado, remoto `origin` por SSH, branch `main`).
- [x] **README limpo para o primeiro commit (28/11):** o diário saiu do `README.md` e veio para este `docs/desenvolvimento.md`. O `README.md` agora é a página pública: o que é, como funciona, requisitos, instalação, uso, limitações e como compilar. Referências pessoais (nome de empresa, outros projetos) foram trocadas por exemplos genéricos (`meu-projeto`) no diário, nos testes e nos comentários. Os testes passaram depois das trocas. O print entrou depois (ver "README público").
- [x] **Release v0.1.0 publicada (28/11) como pré-lançamento:** tag `v0.1.0` (commit `Versão 0.1.0`, que tirou o `-SNAPSHOT` do `pom.xml`), anexo `chaleira-0.1.0-linux-x64.tar.gz` (30 MB, Java 25.0.2 embutido), criada pela página do GitHub porque o `gh` não está instalado. Na tela de nova Release, o pré-lançamento agora fica em "Release label → Pre-release". O pacote passou a levar `docs/imagens/` para o print do README aparecer. O repositório continua privado. **Próxima versão:** o `pom.xml` já voltou para `0.2.0-SNAPSHOT`. Para lançar, repetir: tirar o `-SNAPSHOT`, `./construir.sh`, commit, tag `vX.Y.Z`, push com `--follow-tags` e Release com o `.tar.gz`. **Falta:** testar a instalação a partir do `.tar.gz` baixado da Release (o caminho de quem usa), de preferência num usuário novo do Ubuntu. O primeiro teste (28/11) baixou sem querer o "Source code" que o GitHub anexa sozinho. O `instalar.sh` achou o `pom.xml` e compilou tudo, e só funcionou porque havia JDK 25 e Maven na máquina. O README agora diz para baixar o arquivo em Assets, não o "Source code". **Validado em 28/11:** com o `.tar.gz` certo, o `instalar.sh` foi direto para "Encerrando a Chaleira", sem compilar. Ou seja, o pacote instala sem JDK nem Maven. Como os hooks e a extensão já estavam nesta máquina, a primeira instalação do zero foi testada à parte. **Usuário novo do Ubuntu (28/11):** usuário Padrão, sem nada instalado, com o `.tar.gz` passado pelo `/tmp` (o repositório é privado). O `instalar.sh` rodou até o fim. **Validado nesse usuário:** criou o `settings.json` do zero com os hooks, a extensão ficou ativa depois de sair e entrar, a Chaleira abre pelo menu com o ícone certo, e uma sessão simulada com o hook instalado foi de working para done (com apito) e sumiu no end. **A instalação por outra pessoa está validada.** Só não foi testado ali o "ir para a sessão" com um IDE de verdade.
- [x] **Instalável por outra pessoa** (validado em 28/11 num usuário novo, ver "Release v0.1.0" acima):
  - **Situação em 28/11:** o `./instalar.sh` rodou até o fim nesta máquina. Instalou o app, o hook, o autostart, os hooks no `settings.json` (5 hooks + statusLine, com backup) e a extensão, que ficou marcada em `enabled-extensions`.
  - **Falta:** sair e entrar na sessão, reabrir as sessões do Claude Code e conferir sessões, apito e "ir para a sessão".
  - **Fundo preto na versão instalada (28/11, resolvido):** reinstalado pelo terminal, a chaleira ficou transparente. A causa era mesmo o runtime Java 21 embutido. Confirmado no journal: `transparência: sim (Java 25.0.2+10-69, Oracle Corporation)`. Não foi testado se a rede de segurança detectaria o caso do Java 21 (ver "Limite" abaixo). Histórico: depois do reboot, a chaleira instalada aparece num círculo preto, mesmo aberta pelo menu (não é corrida no login). O runtime embutido é **Java 21.0.13.1** (`lib/runtime/release`, igual em `target/dist`), enquanto o IntelliJ roda com o `openjdk-25` e fica transparente. No shell, `JAVA_HOME` e `jpackage` apontam para o 25, e o `~/.jdks` não tem nenhum 21. Confirmado: o `/usr/bin/jpackage` é o do apt (`/usr/lib/jvm/java-21-openjdk-amd64`). O build rodou num ambiente sem o `JAVA_HOME` (duplo clique?), e o `construir.sh` caiu nesse `jpackage` do PATH. Mudanças feitas:
    - O `construir.sh` não pega mais o primeiro `jpackage` do PATH. Ele usa o `JAVA_HOME` se for Java 25 ou mais novo; senão, o JDK mais novo que achar no PATH, em `~/.jdks` ou em `/usr/lib/jvm`. Abaixo do mínimo, para com uma explicação. O mínimo é `JDK_MINIMO=25`, e dá para mudar pela variável para testar. Ele também mostra a versão do Java que vai embutir.
    - **Rede de segurança no app:** o `PetWindow` pergunta ao Java se há transparência por pixel. Se não houver, a `Chaleira` desenha um disco marrom-escuro com um aro atrás da chaleira, em vez do círculo preto. O log mostra `transparência: sim/não (Java …)`. Para ver esse modo no IntelliJ: `-Dchaleira.solid=true` nas VM options. **Limite:** no caso de hoje o Java não lançou exceção no `setBackground`, ou seja, achava que havia transparência. Então a checagem talvez não pegue esse caso, e é o log que vai dizer.

    **Feito em 28/11:** reinstalado de um terminal, transparente, e o log mostra o Java 25.
  - **Sessões da extensão do VS Code sem "ir para" (28/11):** o hook só reconhecia o terminal integrado (`TERM_PROGRAM`). Agora o `detect_ide()` também reconhece `CLAUDE_CODE_ENTRYPOINT=claude-vscode`. **Validado em 28/11:** a sessão nova da extensão do VS Code funcionou.
  - **Sessões do IntelliJ fora do terminal (28/11, não testado):** para o plugin ou o chat do IntelliJ não há variável conhecida. Por isso, sem as variáveis, o `detect_ide()` sobe a árvore de processos e procura o executável do IDE. Falta reinstalar e conferir se uma sessão aberta pelo plugin ou pelo chat do IntelliJ ganha `"ide": "intellij"`.
  - **Menu do clique direito redesenhado (28/11, não testado):** novo `PetMenu`. O primeiro teste saiu grande demais e sem os interruptores nem o Encerrar. A causa: dentro de uma subclasse de `JComponent`, a constante `WIDTH` era o `ImageObserver.WIDTH` (vale 1), então as linhas ficavam com 1 px de largura. Agora a constante se chama `MENU_WIDTH`, o menu ficou mais compacto (200 px) e os chips da Demonstração quebram linha pelo tamanho do texto. **Validado em 28/11:** ficou bom.
  - **Ícone da Chaleira (28/11, não testado):** o menu de apps mostrava o Duke, o ícone padrão que o `jpackage` usa sem `--icon`, e a dock mostrava "chaleira-App" com um ícone genérico. Agora `Chaleira.icon(size)` desenha a chaleira (Pronto, olhos abertos, centralizada) e:
    - o `construir.sh` grava o PNG com `chaleira.Icone` e passa para o `jpackage --icon`, que o põe em `app/lib/chaleira.png`, para onde os `.desktop` já apontavam;
    - a janela usa o mesmo desenho em `setIconImages`;
    - os `.desktop` ganharam `StartupWMClass=chaleira-App`, o WM_CLASS que o Java tira da classe principal.

    **Resultado em 28/11:** a dock mostrou a chaleira, mas o menu de apps continuou com o Duke, embora o `app/lib/chaleira.png` instalado já fosse a chaleira. O GNOME Shell guarda em cache o ícone de um `Icon=` com caminho absoluto. Por isso o `instalar.sh` agora copia o ícone para `~/.local/share/icons/hicolor/256x256/apps/chaleira.png` e os `.desktop` usam `Icon=chaleira`. Falta reinstalar e conferir. Se o Duke continuar, sair e entrar na sessão.
  - **Ajuste feito:** com duplo clique ("Executar como programa") o terminal fechava ao terminar. Agora o script espera um Enter quando não é rodado de um shell aberto.
  - **`hooks/chaleira.py`:** o hook agora vive no repositório. É o antigo `clawd.py`, mas grava em `~/.claude/chaleira-state/`.
  - **`hooks/configurar_hooks.py`:** põe os hooks da Chaleira no `~/.claude/settings.json` sem mexer no resto. Ele também:
    - remove os hooks do `clawd.py`;
    - migra a `statusLine`, se ela usava o `clawd.py`;
    - faz backup em `settings.json.chaleira-bak`;
    - sem `--aplicar`, só mostra o que mudaria.
  - **`construir.sh` (quem desenvolve):** acha sozinho um JDK com `jpackage` (no `JAVA_HOME`, no PATH ou em `~/.jdks`), compila, testa e gera `target/pacote/chaleira/` e `target/chaleira-<versão>-linux-x64.tar.gz`, que é o que vai para a página de Releases. O `.mvn/settings.xml` vazio continua, agora explicado como "ignorar o settings.xml global de quem compila".
  - **`instalar.sh` (quem usa):** roda de dentro do pacote, ou do repositório, onde chama o `construir.sh` antes. Pergunta antes de mexer no `settings.json` e antes de instalar a extensão. Instala em `~/.local/share/chaleira/{app,hooks}`.
  - **Depois de instalar nesta máquina:** reabrir as sessões do Claude Code (as abertas continuam chamando o `clawd.py` antigo). O `~/.claude/clawd.py` e o `~/.claude/clawd-state/` podem ser apagados depois.
- [x] **Nome novo: Chaleira (28/11).** "Clawd" é o nome do mascote oficial da Anthropic. O que mudou:
  - pacote `clawd` → `chaleira`, classe `Faisca` → `Chaleira`, `-Dclawd.fps` → `-Dchaleira.fps`;
  - jar, app, atalhos `.desktop` e `~/.local/share/chaleira/`;
  - extensão `chaleira-focus@chaleira`, no D-Bus em `/org/chaleira/Focus`.

  O `instalar.sh` remove a instalação antiga "clawd-pet". **Ainda com o nome antigo:** o hook (`~/.claude/clawd.py`, `~/.claude/clawd-state/`), que muda junto com o item abaixo, e a pasta local `~/Documentos/clawd-pet`, que só se renomeia com o IntelliJ e o Claude Code fechados. No GitHub, o repositório se chama `chaleira`. As seções abaixo deste checklist ainda usam os nomes antigos e vão para `docs/desenvolvimento.md`.
- [x] **README público:** escrito em 28/11, com o print da chaleira no estado Pronto. **Imagens novas em 04/12** (branch `docs/readme-imagens`): a chaleira animada no topo (`chaleira-animada.png`, PNG animado, trabalhando 3 s e apitando com o ✓ 4 s, fundo transparente), o painel (`painel.png`) e o popup de diff (`diff.png`), com uma seção nova "Ver o que a sessão mudou". O `chaleira.png` antigo saiu. **Como foram feitas:** nada da tela real. Um programa no scratchpad desenhou os componentes de verdade (`SessionsPanel`, `DiffWindow`, `Chaleira.drawMascot` quadro a quadro, por reflexão) em imagens 2x, com sessões e um repositório de demonstração (`meu-projeto`, código Java inventado), e o `ffmpeg` montou o PNG animado (20 quadros/s). Cuidado aprendido: desenhar em 2x com o Swing calculando o texto em 1x come espaços entre trechos de cor; rodar com `-Dsun.java2d.uiScale=2` resolve. De quebra, o painel corta os nomes dos arquivos em 26 caracteres (com 34 o fim passava da largura e o "e mais N" saía cortado). O programa não ficou no repositório; para refazer as imagens, recriar com essa receita.
- [x] **"Ir para a sessão" validado (28/11):** com uma sessão real do Claude Code, o clique na linha do painel levou direto para a janela do IDE, pela extensão do GNOME.
- [x] **Licença MIT (28/11):** `LICENSE` com `Copyright (c) 2026 LuizFernandoDev`. O README ganhou os selos de licença e "feito por LuizFernandoDev" (link para github.com/xXLuizXx). O `construir.sh` já copia o `LICENSE` para o pacote.
- [x] Apagado o `src/main/resources/META-INF/MANIFEST.MF`, que sobrou do artifact antigo do IntelliJ.
- [x] **Código separado em pacotes (28/11):** antes, tudo ficava em `chaleira`. Agora há `sessao`, `mascote`, `painel`, `aviso`, `ide` e `sistema` (ver "Estrutura"). O `App` ficou só com o `main`. A leitura periódica foi para o `Atualizador`, a regra "alguma sessão terminou?" para o `DetectorDeTermino` e o texto do balão para o `Resumo`. O `PetWindow` recebe o `Apito` pronto, em vez de criar o seu. O `IdeWatcher` agenda a si mesmo. O `construir.sh` agora chama `chaleira.mascote.Icone`. **Cuidado:** as preferências usavam `userNodeForPackage`, e o nó acompanha o pacote. Mudar de pacote apagaria o tamanho, a posição e o som salvos, então agora o nó é fixo: `Preferences.userRoot().node("chaleira")`, o mesmo de antes. O `StateReader` só mudou a linha do `package`. **Validado em 28/11:** compila, os testes passam no IntelliJ, o app abriu com o tamanho salvo (as preferências continuam valendo) e apita. Reinstalado com o `./instalar.sh` sem erros, inclusive a geração do ícone pelo `chaleira.mascote.Icone`.

- [x] **Release v0.1.1 publicada (28/11), a primeira versão oficial ("Latest"):** inclui a regra da sessão travada, o CI e os testes novos. Tag `v0.1.1`, anexo `chaleira-0.1.1-linux-x64.tar.gz`, descrição com instalação, requisitos e o que ela faz. Depois dela, o `pom.xml` voltou para `0.2.0-SNAPSHOT`. **CI verde no GitHub** (primeira execução, Java e Python). A Release v0.1.0 (pré-lançamento antigo) foi apagada, e a página mostra só a 0.1.1. **Repositório público desde 28/11:** a Chaleira está lançada.

- [x] **"Ir para a sessão" no VS Code abria uma janela nova (01/12, corrigido e validado):** às vezes, clicar numa sessão do VS Code abria uma janela nova em vez de trazer a que já existia. A causa: o campo `cwd` dos hooks segue os `cd` do Claude (está na documentação dos hooks). Depois de um `cd src`, a Chaleira procurava a janela "src - Visual Studio Code", não achava e rodava `code …/src`, que abre uma janela nova. Correção:
  - o `chaleira.py` grava `project_dir` (do `CLAUDE_PROJECT_DIR`) e o `IdeLauncher` procura a janela por ele, com o `cwd` de reserva para arquivos antigos;
  - **de quebra, as sessões do chat da extensão do VS Code vão direto para a aba:** o hook grava `chat: true` e, com a janela já focada, o `IdeLauncher` roda `code --open-url "vscode://anthropic.claude-code/open?session=<id>"`. A extensão foca a aba se ela já está aberta. Só acontece se a janela do projeto já estava aberta, porque com uma sessão inexistente a extensão abriria uma conversa nova. Há uma espera de 300 ms entre focar a janela e mandar o link, porque o VS Code entrega o link à janela ativa;
  - no `SessionInfo`, os campos `rootPath` e `chatActive`, lidos pelo `StateReader` (escritos pelo usuário, com revisão do Claude);
  - testes novos em `test_hooks.py`, `StateReaderTest` e `IdeLauncherTest`.

  **IntelliJ:** a documentação do Claude Code para JetBrains não tem nada parecido, e o plugin instalado (`Claude Code [Beta]` 0.1.14) só tem "Send to Claude Code", "Open in terminal" e o visualizador de diff, sem handler de URL. Lá continua indo só até a janela do projeto. Ir até a aba do terminal exigiria um plugin próprio para o IntelliJ. **Pendente:** o painel ainda mostra o nome da pasta do `cwd` (`projectName` no `StateReader`). Depois de um `cd src`, mostra "src"; poderia usar a raiz quando ela existir.

**Fluxo de branches (decidido em 28/11):** a `main` é sempre estável (o que está lançado ou pronto para lançar). Toda mudança vai numa branch criada a partir da `main` (`feat/...`, `fix/...`, `docs/...`) e volta por Pull Request, que roda o CI. Só o dono do repositório faz o merge, depois de avaliar. Quem é de fora contribui por fork e PR. A `main` fica protegida por um ruleset no GitHub: exige PR e o CI ("testes") verde, e bloqueia force push e exclusão. O primeiro PR com esse fluxo foi `docs/fluxo-de-branches`, que registrou esta decisão.

- [x] **Sessões fechadas à mão continuavam no painel (02/12, corrigido e validado):** ao fechar o IntelliJ (ou uma aba do VS Code), o Claude Code morre sem rodar o `SessionEnd`, e o arquivo da sessão nunca era apagado. Em 01/12, uma sessão do IntelliJ fechada na véspera continuava como "Esperando você" 17 h depois, porque o `WAITING` não expira. Confirmado que o processo dela não existia mais. Correção:
  - o `chaleira.py` grava `pid`, `pid_start` e `parent_pid` (ver "Formato do arquivo de estado"). Reconhece o binário `claude` (instalação nativa e extensão do VS Code) e o `node` rodando o pacote npm;
  - o `readAll()` apaga o arquivo e não devolve a sessão quando o processo não existe mais em `/proc`, virou zumbi ou tem outro `starttime`. O arquivo sem `pid` (hook antigo) é apagado depois de `ORPHAN_TTL` (12 h) sem atualização. Antes de apagar, confere se o hook não regravou o arquivo no meio da leitura (caso do `--resume`). O `/proc` é injetável (`new StateReader(dir, proc)`) para os testes;
  - testes novos: `ProcessoTest` e dois do `HookTest` em `test_hooks.py`, e seis em `StateReaderTest` (vivo, morto, número reaproveitado, zumbi, sem `pid` antes e depois do prazo).

  **Validado em 02/12:** depois de reinstalar, a sessão morta de 01/12 (sem `pid`, parada há mais de 12 h) sumiu do painel. **Validado também em 02/12:** com sessões abertas no IntelliJ depois da reinstalação, fechar o IntelliJ fez as sessões sumirem do painel. **Limite:** o `WORKING_TTL` e o `DONE_TTL` continuam valendo para o estado; a limpeza só decide se a linha existe.

- [x] **Release v0.1.2 publicada (04/12) como "Latest":** junta as duas correções depois da 0.1.1: "ir para a sessão" no VS Code pela raiz do projeto, indo direto para a aba do chat (PR #4), e as sessões fechadas à mão sumindo do painel (PR #5). O `pom.xml` foi para `0.1.2` na branch `release/0.1.2` (PR #6). A tag `v0.1.2` fica no commit de merge desse PR. Anexo: `chaleira-0.1.2-linux-x64.tar.gz` (31 MB), compilado da `release/0.1.2`, que tem o mesmo código do merge. A descrição explica a atualização a partir da 0.1.1: rodar o `instalar.sh` de novo e reabrir as sessões, porque o hook mudou. Depois dela, o `pom.xml` voltou para `0.2.0-SNAPSHOT` (branch `chore/pos-0.1.2`). **Roteiro de release usado:** branch `release/X.Y.Z` tirando o `-SNAPSHOT` → PR e merge → `./construir.sh` → tag no commit de merge → Release pela página com o `.tar.gz` → branch devolvendo o `-SNAPSHOT`.

- [x] **Diff por arquivo editado (04/12, validado; PR #11):** primeira das ideias de 02/12. Decisões do usuário: o diff abre numa **janela da própria Chaleira** (`git diff` colorido, igual para qualquer IDE e base da janela "Ver" da próxima ideia), e o painel lista os **arquivos da sessão toda**, não só os do último pedido. O que a documentação dos hooks confirmou: o `PostToolUse` recebe `tool_name` e `tool_input`; no `Write` e no `Edit`, o `tool_input.file_path` é sempre absoluto; ele só dispara quando a ferramenta deu certo (falhas vão para o `PostToolUseFailure`); e os hooks de um mesmo evento rodam em paralelo.
  - **Hook (feito, 42/42 testes Python):** o `chaleira.py` guarda em `files` os arquivos editados por `Write`, `Edit`, `MultiEdit` e `NotebookEdit` (`notebook_path`), sem repetir, o mais recente por último, até 20. Não muda o `settings.json`, porque o `PostToolUse` já chamava o hook. Por causa dos hooks em paralelo, a gravação agora usa uma trava (`fcntl.flock`) e troca o arquivo de uma vez (temporário + `os.replace`). A trava e o temporário ficam na subpasta `.escrita/`, porque o `StateReader` leria como sessão qualquer arquivo solto na pasta de estado (pastas ele ignora). Teste novo com 10 hooks em processos paralelos.
  - **`StateReader` (feito):** lê `files` para o `editedFiles` do `SessionInfo` (lista vazia quando falta, ignora o que não for texto). Escrito pelo Claude a pedido do usuário ("pode fazer tudo").
  - **Painel e janela (feitos):** embaixo da linha de cada sessão que editou algo aparece "✎ c.md, B.java e mais 1 · ver diff ›". O clique abre a `DiffWindow`: os arquivos à esquerda (o mais recente no topo, caminho relativo à raiz do projeto) e o diff colorido à direita, com um botão Atualizar. O diff compara com o último commit, então inclui o que já estava mudado antes da sessão; arquivo novo aparece inteiro; arquivo já commitado mostra "Sem mudanças". O ícone vem da janela do mascote (o `Chaleira.icon` é do pacote `mascote`).
  - **Primeiro teste no app (04/12):** funcionou (sessão real no VS Code, arquivo novo aparecendo inteiro). Pedidos do usuário: deixar a janela mais moderna e o "ver diff" do painel menos discreto. Feito: a janela não mostra mais os cabeçalhos do git; tem cabeçalho com nome, pasta, selo (NOVO, MODIFICADO, APAGADO, SEM MUDANÇAS) e +N −M; numeração antiga e nova; fundo na linha inteira; sem quebra de linha (rola na horizontal); fonte monoespaçada moderna se houver (JetBrains Mono, Fira Code, Ubuntu Mono…); lista lateral com nome, pasta e +N −M, seleção com barra terracota; botão plano "↻ Atualizar". No painel, o texto virou a pílula terracota "± Ver diff", com os nomes em cinza ao lado.
  - **Segundo pedido (04/12):** a janela abria como um programa à parte (barra de título e ícone próprio na dock, "como se fosse outra instância"). Agora é um popup da chaleira, como o painel de sessões: filha do mascote, sem decoração, aberta perto dele, e fecha ao clicar fora. Por ser filha de uma janela sempre por cima, ela também fica por cima de tudo; por isso fecha ao perder o foco. Sem decoração, ela não é redimensionável: o tamanho é até 1040×660, limitado pela tela.
  - **Terceiro pedido (04/12):** arquivo fora de qualquer repositório git mostrava só "não há com o que comparar". Agora mostra o arquivo inteiro (`git diff --no-index /dev/null arquivo`, que funciona fora de um repositório), com o selo FORA DO GIT e "arquivo inteiro · N linhas" no lugar do +N −M, porque não há versão anterior.
  - **Quarto pedido (04/12):** a barra de rolagem parecia antiga, faltava mudar o tamanho do texto e as linhas compridas deixavam a janela larga demais. Feito: `ThinScrollBar` na lista e no diff; botões A− e A+ no cabeçalho, mais Ctrl +, Ctrl −, Ctrl 0 e Ctrl + roda do mouse (de 9 a 26 pt, salvo na preferência `diffFontSize` do nó `chaleira`); quebra de linha no lugar da rolagem horizontal.
  - **Quinto pedido (04/12): cores por linguagem.** Decisão do usuário: usar a biblioteca **RSyntaxTextArea 3.6.3** (BSD-3, ~1,3 MB, embutida no jar pelo shade), e não um colorizador próprio. Só o tokenizador é usado; a `DiffView` continua desenhando. A linguagem vem do nome do arquivo (`FileTypeUtil`); as tabulações viram 4 espaços já no `DiffLines`, para as posições das cores baterem. Comentários em itálico. Como a licença BSD pede o aviso de copyright junto do binário, e o shade pode sobrescrever um `META-INF/LICENSE` com outro, foi criado o `THIRD-PARTY-NOTICES.txt` (RSyntaxTextArea e Jackson, com o NOTICE dele), copiado para o pacote pelo `construir.sh` e citado no README. O `jlink` não precisou de módulo novo (`java.desktop` já traz o `java.xml`), mas convém conferir no próximo `./construir.sh`.
  - **Sexto pedido (04/12):** a cor ficou boa. A quebra na borda da janela incomodava: decisão do usuário, quebrar sempre na **coluna 120**, como num editor, com rolagem horizontal se a janela for mais estreita. E o popup não arrastava: agora arrasta pelo cabeçalho e pelo topo da lista (os rótulos com dica também recebem o ouvinte, porque o tooltip faz o rótulo ficar com os eventos do mouse); maximiza no botão ⤢ ou com dois cliques no cabeçalho, ocupando a tela onde está menos as barras do sistema; arrastar maximizada volta ao tamanho anterior. Sem decoração, o redimensionamento livre (puxar a borda) ainda não existe.
  - **Sétimo pedido (04/12):** a quebra na coluna 120 só vale com a janela normal. Maximizada, as linhas aparecem inteiras (rola na horizontal só o que passar da tela); ao restaurar, a quebra volta.
  - **Testes:** 42/42 Python e 75/75 Java (no `diff`: 11 no `GitDiffTest`, 5 no `DiffLinesTest`, 6 no `DiffViewTest`, 6 no `SyntaxTest`; 3 no `SessionsPanelTest`; 3 novos no `StateReaderTest`).
  - **Validado em 04/12:** pelo usuário no IntelliJ e, depois do merge (PR #11), na versão instalada pelo `./instalar.sh`: numa sessão nova, o diff abriu com as cores por linguagem. Isso confirma que o `jlink` não precisou de módulo novo por causa da RSyntaxTextArea. O `THIRD-PARTY-NOTICES.txt` foi para o pacote (`target/pacote/chaleira/` e o `.tar.gz`). **Limite:** as sessões abertas antes de reinstalar continuam com o hook antigo até editarem algo depois da reinstalação (o caminho do hook é o mesmo, então a próxima edição já entra).
- [x] **Release v0.2.0 publicada (04/12) como "Latest":** a primeira versão com funcionalidade nova desde a 0.1.x. Junta o diff por arquivo editado (PR #11: pílula "Ver diff" no painel, popup com cores por linguagem, que arrasta e maximiza) e a chaleira sem piscar (PR #12, item 2 da lista numerada). O `pom.xml` foi para `0.2.0` na branch `release/0.2.0` (PR #14); a tag `v0.2.0` fica no commit de merge desse PR. Anexo: `chaleira-0.2.0-linux-x64.tar.gz`, gerado pelo `./construir.sh` na `main`. A descrição avisa que o hook mudou: quem atualizar roda o `instalar.sh` de novo e reabre as sessões; e que o diff usa o `git` do sistema. Depois dela, o `pom.xml` foi para `0.3.0-SNAPSHOT` (branch `chore/pos-0.2.0`). **Tropeços desta vez:** o `.tar.gz` em `target/` ainda era o `-SNAPSHOT` de uma reinstalação anterior, então foi preciso rodar o `./construir.sh` de novo depois de atualizar a `main`; e soltar o `.tar.gz` na caixa de descrição da Release dá "We don't support that file type": o anexo vai na área "Attach binaries", abaixo dela.
- [x] **Diff sem os arquivos já commitados e com os `.md` recolhidos (04/12, validado pelo usuário no IntelliJ; branch `feat/esconder-sem-mudancas`):** pedido do usuário, porque incomodava ver na lista arquivos que só diziam "Sem mudanças desde o último commit". Agora o popup roda o git para todos os arquivos editados e mostra na lista só os que têm mudança (`DiffWindow.pending`); enquanto o git roda, a lista fica vazia com "Rodando git diff…", para os commitados não aparecerem e sumirem. Se nenhum sobrar, uma mensagem só: "Nada pendente". O Atualizar mantém o arquivo escolhido. Não pesa: usa o git que o popup já rodava. **Limite:** o painel continua mostrando a pílula "Ver diff" mesmo com tudo commitado, porque não roda o git (ver "Melhorias no diff" em "Ideias para versões futuras"). **`.md` recolhidos (também pedido em 04/12):** os `.md`/`.markdown`, geralmente anotações que não vão para o repositório, vão para o fim da lista sob a linha "▸ .md (N)", fechada a cada sessão aberta; clicar nela abre ("▾") ou fecha, e a seleção volta ao arquivo que estava aberto. Se só houver `.md`, o grupo já abre. Se o arquivo pedido pelo painel for um `.md` com o grupo fechado, abre o primeiro arquivo comum. Testes: `DiffWindowTest` (6); 82/82 Java.
- [x] **`gh` instalado e issues de ideias (04/12):** o GitHub CLI está instalado e logado (conta do dono, protocolo SSH). Ele permite criar issues, labels e conferir PRs pelo terminal. A label `ideia` (cor `#D97757`) foi criada, e o link "issues com o rótulo ideia" do README deixou de abrir vazio. Issues abertas: **#8** "Ver o que cada sessão está fazendo pelo painel" e **#9** "Responder ao agente pela chaleira". Os textos são para quem usa; os detalhes técnicos ficam aqui no diário. **Cuidado:** com a VPN do usuário ligada, o `git pull` e o `git push` por SSH travam sem mostrar erro.

**Grande objetivo depois da 0.2.0:** facilitar a vida de quem trabalha com muitas sessões ao mesmo tempo. A Chaleira vira o lugar para **ver o que cada sessão está fazendo e responder a ela**, sem abrir o IDE nem o terminal (ver "Ideias para versões futuras"). É o diferencial do projeto. Ordem sugerida em 29/11: feed de atividade → visualizador da conversa → responder ao agente → terminal de verdade, só se fizer falta. Em 02/12 o usuário detalhou três passos concretos (ver "Ideias de 02/12" em "Ideias para versões futuras"), na ordem sugerida: diff por arquivo → "Ver" a sessão → responder.

**Ideias para a 0.2.0** (da conversa de 28/11): nomes de classes num idioma só (hoje há `PetWindow`/`SessionsPanel` ao lado de `Apito`/`Atualizador`; o prefixo `Pet` sobrou do nome antigo); `java.util.logging` no lugar do `System.out`; um `CHANGELOG.md`; GIF e print do painel no README.

0. **CI e testes onde havia risco (28/11, para a primeira versão):**
   - **CI:** `.github/workflows/testes.yml` roda `mvn test` (Java 25 Temurin) e os testes Python a cada push e pull request. Selo "testes" no README. No repositório privado, usa os minutos grátis do GitHub Actions. Público, é grátis.
   - **`hooks/test_hooks.py`** (`python3 -m unittest discover -s hooks -v`), sem tocar no `~/.claude` de verdade. Testa o `configurar_hooks.py`: criar o `settings.json` do zero, backup, JSON inválido intacto, preservar hooks e configurações do usuário, rodar duas vezes dar o mesmo resultado, trocar hooks antigos (`clawd.py` ou de outro caminho) e migrar só a statusLine do `clawd.py`. Testa também o `chaleira.py`: arquivo de estado, `end` apagando, lembretes do sistema não virarem pedido, `session_id` não sair da pasta, limpeza de texto.
   - **`DetectorDeTerminoTest`** e **`ResumoTest`**, em `chaleira.aviso`.
   - Antes disso, o `configurar_hooks.py`, que mexe no `settings.json` de quem instala, não tinha teste nenhum.
1. **Regra da sessão travada (28/11, feita; testes passando no IntelliJ):** se a sessão morrer sem o `SessionEnd`, o arquivo fica eternamente como `working`. Agora o `effectiveState()` transforma um `WORKING` sem atualização há mais de `WORKING_TTL` (30 min) em IDLE, do mesmo jeito que o `DONE` expira com o `DONE_TTL` (10 min). Vale para a chaleira, o painel e o balão, que usam o `effectiveState()`. O `WAITING` continua sem expirar, de propósito (`effectiveStateWaitingNaoExpira`). Era um exercício do usuário, mas ele pediu ao Claude para escrever, para entrar na primeira versão. Testes novos: `effectiveStateWorkingRecenteContinuaWorking` (29 min), `effectiveStateWorkingTravadoViraIdle` (31 min) e `workingTravadoNaoGanhaDeDoneRecente`. **Limite conhecido:** uma ferramenta que rode mais de 30 min sem terminar (um build muito longo) faz a sessão aparecer como Pronto até a ferramenta acabar. **A sessão morta continua no painel**, como "Pronto", porque o arquivo nunca é apagado. Limpar arquivos muito antigos pode ficar para a 0.2.0.
2. **Os estados animados piscavam (04/12, corrigido, medido e validado; PR #12).** O IDLE já tinha ficado estável depois de desenhar via `BufferedImage` e só redesenhar quando muda; os estados animados redesenham 25 vezes por segundo e piscavam.
   - **Como foi medido (04/12, com autorização do usuário para rodar o app):** a Chaleira do worktree rodou com cada opção, o gravador do GNOME (`org.gnome.Shell.Screencast.ScreencastArea`, chamado por um script Python que mantém a conexão D-Bus aberta, senão a gravação para) gravou 6 s da janela a 60 quadros por segundo, e o `ffmpeg` (`signalstats`) mediu o brilho de cada quadro. Nos quadros da piscada, a chaleira some inteira: a tela mostra a janela limpa antes do desenho. O `x11grab` não serve: no XWayland ele não vê a janela de verdade.
   - **Resultado, em % de quadros sem a chaleira:** normal 34%; sem o recorte em círculo (`setShape`) 37%; `-Dsun.java2d.xrender=false` mais da metade; `-Dsun.java2d.opengl=true` 35% e perde a transparência (disco preto); `-Dsun.java2d.pmoffscreen=false` 37%; `-Dswing.bufferPerWindow=false/true` 32% e 22%; **sem transparência (`-Dchaleira.solid=true`) 0%**. Ou seja, a piscada vem do redesenho do Swing numa janela transparente, não das opções do Java2D.
   - **Correção:** a `Chaleira` não chama mais `repaint()` a cada quadro. O `paintNow()` desenha no buffer e copia a imagem direto na janela (`getGraphics()`, composição `Src`), substituindo a janela inteira numa operação só. O `paintComponent` continua para quando a janela aparece ou é descoberta. **Medido depois: 0% de quadros vazios**, com e sem transparência, e a animação lisa (25 quadros por segundo; o `freezedetect` não achou trecho parado).
   - **Disco branco ao abrir (04/12, corrigido):** o usuário viu um fundo branco rápido quando a chaleira abre. Medido: a versão antiga não mostrou em nenhuma de 5 aberturas; com a cópia direta, um disco branco aparecia por ~30 ms em 3 de 5. A cópia direta rodava enquanto a janela ainda estava sendo montada. Primeiro ajuste: no primeiro segundo, desenhar pelo Swing; tirou o disco branco, mas a chaleira piscava logo depois de abrir (o caminho do Swing pisca). Ajuste final: no primeiro segundo depois do primeiro desenho (`SETTLE_NANOS`), a chaleira fica parada no primeiro desenho, e o que mudar nesse tempo é desenhado quando ele passa (`pending`). Medido: 5 de 5 aberturas sem disco branco e sem sumir, e a piscada continua em 0%.
   - **Tentado antes e desfeito:** animação em passos de 0,25 s (4 redesenhos por segundo). Piscava menos, mas parecia travando.
   - **Validado em 04/12:** pelo usuário no IntelliJ e, depois do merge (PR #12), na versão instalada: não pisca nem ao abrir nem durante a animação.
   - A opção de quadros por segundo se chama `-Dchaleira.fps` desde a troca de nome.
3. **Marcar como visto:** o clique agora abre o painel, então limpar o DONE passa a ser uma ação dentro dele. Ideia: ir para a sessão pela linha também conta como visto.
4. **Terminar de validar a chaleira e o painel.** Já validado em 28/11: compila, o `StateReaderTest` passa 11/11, o DONE aparece com o ✓ e o vapor, e o painel abre acima da chaleira com as sessões reais. Falta:
   - os estados WORKING e WAITING (Demonstração);
   - o vapor visível em fundo claro;
   - o painel fechando ao clicar fora (no XWayland o foco pode não avisar);
   - **ir para a sessão (28/11, extensão ainda não compilada nem testada):**
     - Só o launcher não bastou: o IntelliJ roda nativo no Wayland e o GNOME não deixa focar.
     - O `xdotool` não enxerga janelas nativas do Wayland, e o usuário não quer exigir instalações à parte.
     - Por isso agora há a extensão. Para testar:
       1. rodar o `IdeLauncherTest`;
       2. rodar o `./instalar.sh` (aceitar a extensão), sair e entrar na sessão;
       3. confirmar que `gnome-extensions list --enabled` mostra `clawd-pet-focus@clawd-pet`;
       4. com o IntelliJ minimizado, clicar numa linha do painel.
     - O `xdotool` instalado durante o diagnóstico não é mais necessário.

   - **apito ao terminar:** validado em 28/11 que compila e sai som pelo PipeWire (Demonstração → DONE). O plano B com o `pw-play` não foi necessário. Falta conferir se uma sessão real terminando apita, inclusive com outra ainda trabalhando. Se o tom incomodar no fone, baixar o `VOLUME` (hoje 0.22).

   O layout com o primeiro pedido em negrito foi validado em 28/11.

   Depois, rodar o `./instalar.sh`.
5. **Validar o autostart escondido no próximo login.** O resto foi validado em 28/11, pelo journal: abrir pelo menu, "Esconder até abrir um IDE" e reaparecer ao reabrir o VS Code (snap). Os logs do Faísca ficam em `journalctl --user | grep clawd-pet.desktop`.

## Concluído

- **`StateReader` (28/11):** a primeira versão do `readAll()` e do `aggregate()` foi escrita pelo Claude a pedido do usuário. O `StateReaderTest` passa inteiro (8/8) e o app real reage à sessão simulada (working → done → end).

## Decisões já tomadas

- **Java, e não uma extensão do GNOME:** o usuário prefere Java, e o teste mostrou que via XWayland o `alwaysOnTop` funciona. Plano B, se precisar: extensão do GNOME em GJS.
- **Tamanho padrão de 56 px:** 120 px ocupava espaço demais.
- **DONE sem bochechas coradas nem olhos ^ ^:** o usuário achou feminino.
- **Chaleira em vez de rosto com raios (28/11):** o círculo com 8 raios lembrava o desenho do vírus da covid. Uma bolinha com antena foi testada e rejeitada por ser genérica: já existem vários pets públicos para o Claude Code (claude-pet, claude-buddy, Hopet, claudlet…) com um bichinho e 3 ou 4 estados. A chaleira diferencia pela metáfora (apita quando termina).
- **Extensão própria do GNOME para focar janelas (28/11):** no Wayland, só código dentro do GNOME pode focar a janela de outro app (o IntelliJ roda nativo no Wayland). Foram descartados:
  - o `xdotool` e um script Python com a `libX11`, que só alcançam janelas do XWayland;
  - a extensão de terceiros "Activate Window By Title", que é mais uma instalação manual e uma dependência externa;
  - voltar o IntelliJ para o XWayland.

  Critério do usuário: quem instala o pet não deve precisar instalar outras coisas à mão. Por isso o instalador traz a extensão e pede aprovação.
- **Uma chaleira só + painel no clique (28/11):** uma chaleira por sessão, lado a lado, poluiria a tela. O mascote mostra o estado mais urgente e o detalhe por sessão fica no painel.

## Ideias para versões futuras

- **Ver o que acontece em cada sessão pelo painel (29/11, ideia do usuário para quem usa muitas sessões; issue #8).** Não dá para embutir o terminal real de uma sessão: ele pertence a outro programa. Caminhos, do mais simples ao mais pesado:
  1. **Feed de atividade:** o hook `PostToolUse` recebe o nome da ferramenta e os dados dela (comando, arquivo). O `chaleira.py` gravaria as últimas ações no arquivo da sessão, e o painel mostraria, por exemplo, "rodando `mvn test`" ou "editou `StateReader.java`". Barato e já responde "o que cada uma está fazendo?".
  2. **Visualizador da conversa:** os hooks recebem o caminho do *transcript* da sessão (a conversa inteira, em JSONL). A Chaleira leria esse arquivo e mostraria, só para leitura, as últimas mensagens e ações. Junto com "responder pelo mascote", fecha o ciclo: ver a dúvida e responder sem trocar de janela.
  3. **Terminal de verdade:** só com as sessões rodando dentro do `tmux`. A Chaleira espelharia a tela (`tmux capture-pane`) ou mostraria um terminal interativo com o JediTerm, o componente de terminal do IntelliJ, que funciona em Swing. Obriga o usuário a mudar o jeito de abrir as sessões.

  **Cuidados:** o transcript tem tudo o que foi conversado, então deve ser lido só localmente e nunca enviado a lugar nenhum. Painel com muitas sessões e atividade ao vivo precisa continuar leve (ler só o fim do transcript, não o arquivo inteiro a cada 500 ms). Conferir na documentação atual dos hooks os campos usados (dados da ferramenta no `PostToolUse`, `transcript_path`).

- **Responder ao agente pelo mascote (prioridade: é o que deve tornar a Chaleira única; reforçado pelo usuário em 28/11; issue #9):** quando o agente tiver uma dúvida, o usuário conversa com a chaleira e ela repassa a resposta para a sessão, sem precisar abrir o IDE nem o terminal. Os outros pets públicos só mostram estado; nenhum conhecido deixa responder. Cuidados levantados em 28/11:
  - **Segurança:** se a resposta chega ao hook por um socket local, qualquer programa do computador poderia mandar "permitir" ou um texto qualquer para o agente. Precisa de um segredo compartilhado (um token num arquivo só do usuário, `chmod 600`) ou de um socket Unix com permissão restrita, em vez de uma porta TCP aberta.
  - **Clique por engano:** a chaleira fica sempre por cima. Aprovar uma permissão não pode ser um clique só num lugar onde o mouse passa sem querer. Mostrar o que está sendo aprovado (comando, arquivo) antes de confirmar.
  - **O terminal continua valendo:** se o usuário responder pelo terminal, a pergunta some da chaleira. Se ninguém responder pela chaleira, o fluxo normal do Claude Code segue.
  - **Conferir a documentação atual dos hooks** antes de começar: os caminhos abaixo foram levantados de memória e podem ter mudado.

  Caminhos a investigar na documentação de hooks do Claude Code:
  - **Pedido de permissão (sim/não):** um hook de permissão pode segurar a resposta enquanto espera o mascote, por um socket local como o do `SingleInstance`, e devolver permitir ou negar. Se ninguém responder, cai no prompt normal do terminal.
  - **Texto livre depois que a sessão termina:** o hook `Stop` pode devolver `decision: block` com um texto, e o Claude continua usando esse texto como instrução. O hook precisaria esperar a resposta do painel, com um tempo limite.
  - **Plano C:** rodar as sessões dentro do `tmux` e o mascote digitar a resposta com `tmux send-keys`.
- **Ideias de 02/12 (do usuário), detalhando as duas acima:**
  1. **Responder às dúvidas do Claude pela chaleira (issue #9):** a linha da sessão no painel se expande e mostra o que está sendo pedido (o comando, o arquivo), com os botões Negar e Permitir e um campo de texto para responder.
  2. **"Ver" a sessão terminada:** um botão na linha abre uma janela separada com o fim da conversa (o transcript) e um campo para mandar uma nova instrução. O mecanismo seria o mesmo da 1: o hook `Stop` segura a sessão, com um tempo limite, esperando a resposta.
  3. **Diff por arquivo editado:** o hook `PostToolUse` guarda os arquivos que a sessão editou, e o painel mostra um botão de diff para cada um. O diff abriria com `git diff` no terminal, no diff do IDE (`code --diff`) ou colorido na janela da 2.

  **Peso:** ler o transcript só ao abrir a janela e só o fim dele, nunca no ciclo de 500 ms. **Ordem sugerida:** diff → ver → responder, do mais simples ao que exige o hook segurando a sessão. **Antes da 1 e da 2:** conferir na documentação atual dos hooks o `Stop` com `decision: block`, o pedido de permissão e as perguntas que o Claude faz ao usuário, porque o levantamento foi de memória. A leitura dos campos novos no `StateReader` fica com o usuário, com dicas do Claude.
- **Melhorias no diff (pedidas pelo usuário em 04/12):**
  1. **Esconder a pílula "Ver diff" quando tudo já foi commitado** (a lista do popup já esconde os commitados desde 04/12). O painel não pode rodar o git a cada 500 ms. Caminho leve: um cache por arquivo (resultado + data de modificação do arquivo + `HEAD` do repositório), atualizado numa thread à parte a cada poucos segundos, que só roda o git quando um dos dois muda; o painel só lê o cache. Opcional: só se a pílula aparecendo à toa incomodar.
  2. ~~Arquivos `.md` agrupados e recolhidos~~: feito em 04/12 (ver o item no Status). Era agrupar e recolher, não mostrar o markdown renderizado.
- **Pacote `.deb` para distribuir:** `jpackage --type deb` com as dependências declaradas (`python3`, `libglib2.0-bin` por causa do `gdbus`), que o `apt` mostra e pede aprovação. A extensão iria para todos os usuários em `/usr/share/gnome-shell/extensions/`. O hook `clawd.py` e a configuração dos hooks em `~/.claude/settings.json` também precisariam de um passo de instalação.
- **Referência para ideias de painel:** a extensão do GNOME do ai-usagebar, já instalada em `~/.local/share/gnome-shell/extensions/ai-usagebar@akitaonrails.github.io/`.
