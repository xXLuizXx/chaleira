# A janela de diff, em detalhes

[English](diff.md) | **Português** · [Voltar ao README](../README.pt-BR.md)

Clique em **± Diff** embaixo de uma sessão no painel. Junto da chaleira, abre a lista dos arquivos que a sessão mudou **no seu último pedido** e o diff de cada um desde o último commit.

## Lendo o diff

- Cores por linguagem (Java, Python, JavaScript, JSON, shell, XML, YAML, Markdown e muitas outras), numeração das linhas e contagem `+N −M`.
- O arquivo inteiro, com setinhas na margem para abrir e recolher classes, métodos e outros blocos, como nos IDEs: os blocos com mudança abrem abertos e os sem mudança, recolhidos. Em linguagens sem blocos, como texto e Markdown, os trechos sem mudança viram "⋯ N linhas sem mudança".
- O texto se seleciona com o mouse e se copia com Ctrl+C ou pelo clique direito.
- **Ctrl+F** busca no arquivo aberto, inclusive dentro dos blocos recolhidos, que abrem sozinhos ao chegar na ocorrência. Enter (ou F3) vai para a próxima, Shift+Enter para a anterior e Esc fecha a busca.
- Texto maior ou menor com A− e A+ (ou Ctrl + roda do mouse). A janela arrasta pelo cabeçalho e maximiza no ⤢.
- Fecha no ✕, com Esc ou clicando fora.

## Quais arquivos aparecem

- A cada pedido novo, a lista começa do zero: depois de pedir uma mudança num service e depois outra num controller, o topo mostra só o controller.
- A lista mostra o que a sessão mudou, editando ou por comandos (por exemplo `git apply mudanca.diff`, `cp` ou `sed -i`): conta o arquivo que mudou enquanto o comando dela rodava.
- Arquivos já commitados não aparecem. Anotações `.md` ficam recolhidas no fim da lista (clique em "▸ .md" para ver).
- Um arquivo fora de um repositório git aparece inteiro.
- Se o último pedido não mudou arquivos, o painel avisa "nada mudou neste pedido" e a pílula "± Diff" fica apagada, sem clique.

## Grupos dos repositórios

Embaixo da lista, cada repositório onde a sessão mexeu (neste pedido ou antes) ganha um grupo recolhido com o nome dele ("▸ meu-projeto"), com tudo o que está pendente ali, inclusive o que você editou à mão ou outra sessão mudou. Os repositórios do último pedido vêm primeiro.

## Diff anterior

**± Diff anterior** abre a mesma janela com os arquivos do pedido anterior que mudou algo, por exemplo depois de um pedido que só gerou a descrição de um PR. Ele só aparece a partir do segundo pedido que muda arquivos. Se o que esse pedido mudou já foi commitado, a lista fica vazia, porque o diff é sempre contra o último commit.

## Requisitos

Precisa do `git`.
