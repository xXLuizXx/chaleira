#!/usr/bin/env bash
# Compila a Chaleira e monta o pacote para distribuir (o que vai na página de Releases):
#
#   target/pacote/chaleira/                       pasta pronta para o instalar.sh
#     app/                                        app com o Java embutido (jpackage)
#     hooks/chaleira.py, hooks/configurar_hooks.py
#     gnome-extension/chaleira-focus@chaleira/
#     instalar.sh, README.md, README.pt-BR.md, LICENSE, THIRD-PARTY-NOTICES.txt
#   target/chaleira-<versão>-linux-x64.tar.gz     a mesma pasta, compactada
#
# Precisa de: um JDK 25+ com o jpackage e o Maven. Quem só quer usar a Chaleira não precisa
# disso: baixa o .tar.gz pronto e roda o instalar.sh.
#
# Uso: ./construir.sh
# Variáveis opcionais: JAVA_HOME (JDK a usar), JDK_MINIMO (padrão 25) e MVN (comando do Maven).
set -euo pipefail

cd "$(dirname "$0")"

# O jpackage embute no app o Java do JDK que o roda, então a escolha do JDK decide o Java de
# quem instala. Versão mínima: a validada com a janela transparente (o 25, no IntelliJ). Em
# 28/11 o app gerado com o Java 21 do apt saiu com fundo preto.
JDK_MINIMO="${JDK_MINIMO:-25}"

# Versão principal (ex.: 25) do JDK na pasta $1, lida do arquivo "release".
versao_jdk() {
    sed -n 's/^JAVA_VERSION="\([0-9]*\).*/\1/p' "$1/release" 2>/dev/null
}

# Lugares onde costuma haver um JDK: PATH, os baixados pelo IntelliJ e os do sistema (apt).
candidatos_jdk() {
    if command -v jpackage >/dev/null; then
        dirname "$(dirname "$(readlink -f "$(command -v jpackage)")")"
    fi
    ls -d "$HOME"/.jdks/*/ /usr/lib/jvm/*/ 2>/dev/null || true
}

# Usa o JAVA_HOME se ele for novo o bastante. Senão, o JDK mais novo com jpackage que achar.
achar_jdk() {
    local dir real v melhor="" melhor_v=0
    if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/jpackage" ]; then
        v=$(versao_jdk "$JAVA_HOME")
        if [ "${v:-0}" -ge "$JDK_MINIMO" ]; then
            echo "$JAVA_HOME"
            return
        fi
        echo "Aviso: o JAVA_HOME ($JAVA_HOME) é Java ${v:-?}; procurando um JDK $JDK_MINIMO ou mais novo." >&2
    fi
    while read -r dir; do
        real=$(readlink -f "$dir") || continue
        [ -x "$real/bin/jpackage" ] || continue
        v=$(versao_jdk "$real")
        if [ "${v:-0}" -gt "$melhor_v" ]; then
            melhor=$real
            melhor_v=$v
        fi
    done < <(candidatos_jdk)
    if [ -z "$melhor" ] || [ "$melhor_v" -lt "$JDK_MINIMO" ]; then
        return 1
    fi
    echo "$melhor"
}

if ! JAVA_HOME=$(achar_jdk); then
    echo "Não achei um JDK $JDK_MINIMO ou mais novo com o jpackage (procurei no JAVA_HOME, no PATH,"
    echo "em ~/.jdks e em /usr/lib/jvm). Baixe um, por exemplo pelo IntelliJ (Project Structure ->"
    echo "SDKs -> Download JDK), e rode de novo ou aponte para ele:"
    echo "    JAVA_HOME=/caminho/do/jdk ./construir.sh"
    echo "Para testar com um JDK mais antigo, mesmo assim: JDK_MINIMO=21 ./construir.sh"
    exit 1
fi
export JAVA_HOME
MVN="${MVN:-mvn}"
if ! command -v "$MVN" >/dev/null; then
    echo "Não achei o Maven. Instale com: sudo apt install maven"
    exit 1
fi

VERSAO=$(sed -n 's:.*<version>\(.*\)</version>.*:\1:p' pom.xml | head -1)
echo "==> Chaleira $VERSAO, JDK em $JAVA_HOME"
# O jpackage embute ESTE Java no app: mostrar a versão evita surpresas (em 28/11 um
# instalar.sh rodado fora do shell pegou outro JDK e o app saiu com o fundo preto).
"$JAVA_HOME/bin/java" -version 2>&1 | head -1 | sed 's/^/    /'

# O -s .mvn/settings.xml (vazio) ignora o ~/.m2/settings.xml de quem compila (mirrors
# corporativos etc.) e baixa as dependências direto do Maven Central.
echo "==> Compilando e testando com o Maven"
"$MVN" -q -s .mvn/settings.xml clean package

echo "==> Gerando o ícone a partir do desenho da Chaleira"
# Sem o --icon, o jpackage usa o ícone padrão do Java (o Duke) em app/lib/chaleira.png.
"$JAVA_HOME/bin/java" -Djava.awt.headless=true -cp target/chaleira.jar chaleira.mascote.Icone target/chaleira.png 256

echo "==> Gerando o app com o jpackage"
mkdir -p target/jpackage-input
cp target/chaleira.jar target/jpackage-input/
"$JAVA_HOME/bin/jpackage" --type app-image \
    --name chaleira \
    --icon target/chaleira.png \
    --app-version "${VERSAO%-SNAPSHOT}" \
    --dest target/dist \
    --input target/jpackage-input \
    --main-jar chaleira.jar \
    --main-class chaleira.App \
    --add-modules java.desktop,java.sql

echo "==> Montando o pacote"
PACOTE=target/pacote/chaleira
rm -rf target/pacote
mkdir -p "$PACOTE/hooks" "$PACOTE/gnome-extension"
cp -r target/dist/chaleira "$PACOTE/app"
cp hooks/chaleira.py hooks/configurar_hooks.py "$PACOTE/hooks/"
cp -r gnome-extension/chaleira-focus@chaleira "$PACOTE/gnome-extension/"
cp instalar.sh README.md README.pt-BR.md "$PACOTE/"
mkdir -p "$PACOTE/docs" && cp -r docs/imagens "$PACOTE/docs/"   # imagens que o README mostra
cp docs/diff.md docs/diff.pt-BR.md "$PACOTE/docs/"   # detalhes do diff, com link no README
[ -f LICENSE ] && cp LICENSE "$PACOTE/"
cp THIRD-PARTY-NOTICES.txt "$PACOTE/"   # avisos das bibliotecas embutidas no jar

ARQUIVO="target/chaleira-$VERSAO-linux-$(uname -m | sed 's/x86_64/x64/').tar.gz"
tar -czf "$ARQUIVO" -C target/pacote chaleira

echo
echo "Pronto: $PACOTE (para o instalar.sh) e $ARQUIVO (para a página de Releases)."
