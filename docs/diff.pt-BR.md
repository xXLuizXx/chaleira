# A janela de diff, em detalhes

[English](diff.md) | **Português** · [Voltar ao README](../README.pt-BR.md)

Clique em **± Diff** embaixo de uma sessão no painel. Junto da chaleira, abre a lista dos arquivos que a sessão mudou **no seu último pedido** e o diff do que esse pedido mudou em cada um.

## Lendo o diff

- Cores por linguagem (Java, Python, JavaScript, JSON, shell, XML, YAML, Markdown e muitas outras), numeração das linhas e contagem `+N −M`.
- O arquivo inteiro, com setinhas na margem para abrir e recolher classes, métodos e outros blocos, como nos IDEs: os blocos com mudança abrem abertos e os sem mudança, recolhidos. Em linguagens sem blocos, como texto e Markdown, os trechos sem mudança viram "⋯ N linhas sem mudança".
- O texto se seleciona com o mouse e se copia com Ctrl+C ou pelo clique direito.
- **Ctrl+F** busca no arquivo aberto, inclusive dentro dos blocos recolhidos, que abrem sozinhos ao chegar na ocorrência. Enter (ou F3) vai para a próxima, Shift+Enter para a anterior e Esc fecha a busca.
- Texto maior ou menor com A− e A+ (ou Ctrl + roda do mouse). A janela arrasta pelo cabeçalho e maximiza no ⤢.
- Fecha no ✕, com Esc ou clicando fora.

## Quais arquivos aparecem

- A cada pedido novo, a lista começa do zero: depois de pedir uma mudança num service e depois outra num controller, o topo mostra só o controller.
- Os arquivos vêm agrupados por pasta ("▾ src/main (3)"); um clique na pasta recolhe. Embaixo de cada nome, "criado" ou "modificado".
- A lista mostra o que a sessão mudou, editando ou por comandos (por exemplo `git apply mudanca.diff`, `cp` ou `sed -i`): conta o arquivo que mudou enquanto o comando dela rodava. Fora de um repositório git, os comandos são vigiados na pasta deles e nas pastas e arquivos que eles citam.
- **O diff mostra só o que o pedido mudou.** Antes da primeira mudança em cada arquivo num pedido, o hook guarda uma cópia dele, e o diff compara com essa cópia. Um arquivo mexido em dois pedidos mostra só a mudança do último, e um arquivo já commitado continua mostrando o que o pedido fez nele. Um arquivo criado pelo pedido aparece inteiro, com o selo CRIADO.
- Sem a cópia, o diff é contra o último commit, como antes: arquivos mudados por um comando numa pasta só vigiada, arquivos acima de 1 MB e sessões abertas antes de atualizar. Um arquivo fora de um repositório git sem a cópia aparece inteiro.
- Um arquivo que terminou igual a antes do pedido não aparece. Anotações `.md` ficam recolhidas no fim da lista (clique em "▸ .md" para ver).
- As cópias ficam no seu computador, em `~/.claude/chaleira-state/.pedidos/`, só com permissão para você, e são apagadas quando a sessão termina. Ficam só as do último pedido e do anterior.
- Se o último pedido não mudou arquivos, o painel avisa "nada mudou neste pedido" e a pílula "± Diff" fica apagada, sem clique.

## Grupos dos repositórios

Embaixo da lista, cada repositório onde a sessão mexeu (neste pedido ou antes) ganha um grupo recolhido com o nome dele ("▸ meu-projeto"), com tudo o que está pendente ali, inclusive o que você editou à mão ou outra sessão mudou. Os repositórios do último pedido vêm primeiro. Nesses grupos o diff é contra o último commit: um arquivo que também está no topo mostra ali tudo o que está pendente nele, não só o que o pedido mudou.

## Diff anterior

**± Diff anterior** abre a mesma janela com os arquivos do pedido anterior que mudou algo, por exemplo depois de um pedido que só gerou a descrição de um PR. Ele só aparece a partir do segundo pedido que muda arquivos. Ele também compara com as cópias de antes daquele pedido, então continua funcionando depois de um commit.

## Requisitos

Precisa do `git`.
