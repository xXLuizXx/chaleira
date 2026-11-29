#!/usr/bin/env bash
# Instala a Chaleira para o usuário atual. Roda de dois jeitos:
#   - dentro do pacote baixado da página de Releases (pasta com app/, hooks/, gnome-extension/);
#   - dentro do repositório: aí compila antes com o ./construir.sh (precisa de JDK e Maven).
#
# O que instala:
#   ~/.local/share/chaleira/app/                  o app, com o Java embutido
#   ~/.local/share/chaleira/hooks/                o hook que grava o estado das sessões
#   ~/.claude/settings.json                       hooks do Claude Code (pergunta antes)
#   ~/.config/autostart/chaleira.desktop          abre escondida no login (--background)
#   ~/.local/share/applications/chaleira.desktop  entrada no menu do GNOME
#   ~/.local/share/gnome-shell/extensions/chaleira-focus@chaleira/
#       extensão do GNOME para focar a janela do IDE (pergunta antes)
#
# Precisa de: python3 (o hook) e, para o "ir para a sessão", GNOME 45 ou mais novo.
set -euo pipefail

# Aberto por duplo clique ("Executar como programa"), o terminal fecha assim que o script
# termina, com sucesso ou com erro. Nesse caso, espera um Enter para dar tempo de ler.
PAI=$(ps -o comm= -p "$PPID" 2>/dev/null || true)
case "$PAI" in
    bash|zsh|fish|sh|dash) ;;
    *) if [ -t 0 ]; then trap 'echo; read -r -p "Pressione Enter para fechar. " || true' EXIT; fi ;;
esac

cd "$(dirname "$0")"
if [ -d app ]; then
    ORIGEM=.
elif [ -f pom.xml ]; then
    ./construir.sh
    ORIGEM=target/pacote/chaleira
else
    echo "Rode o instalar.sh de dentro do pacote da Chaleira ou do repositório."
    exit 1
fi

BASE="$HOME/.local/share/chaleira"
DEST="$BASE/app"
HOOK="$BASE/hooks/chaleira.py"
LAUNCHER="$DEST/bin/chaleira"
PRECISA_RELOGIN=0

# Pergunta [S/n]; sem terminal (ex.: rodando por outro programa), assume sim.
confirmar() {
    local resposta="s"
    if [ -t 0 ]; then
        read -r -p "    $1 [S/n] " resposta || true
    fi
    case "${resposta:-s}" in
        [nN]*) return 1 ;;
        *) return 0 ;;
    esac
}

if ! command -v python3 >/dev/null; then
    echo "A Chaleira precisa do python3 (para o hook do Claude Code). Instale com: sudo apt install python3"
    exit 1
fi

echo "==> Encerrando a Chaleira em execução, se houver"
(echo quit > /dev/tcp/127.0.0.1/47219) 2>/dev/null || true
pkill -f 'clawd-pet/clawd-pet.jar' || true   # versão bem antiga do projeto (clawd-pet)
sleep 1

echo "==> Removendo a instalação antiga (clawd-pet), se houver"
rm -rf "$HOME/.local/share/clawd-pet"
rm -f "$HOME/.config/autostart/clawd-pet.desktop" "$HOME/.local/share/applications/clawd-pet.desktop"

echo "==> Instalando o app e o hook em $BASE"
rm -rf "$DEST" "$BASE/hooks"
mkdir -p "$BASE/hooks"
cp -r "$ORIGEM/app" "$DEST"
cp "$ORIGEM/hooks/chaleira.py" "$ORIGEM/hooks/configurar_hooks.py" "$BASE/hooks/"

# Ícone no tema do usuário, referido pelo nome nos .desktop. Com um caminho absoluto
# (Icon=.../app/lib/chaleira.png), o GNOME Shell guarda o ícone em cache pelo caminho e
# continua mostrando o antigo depois de reinstalar; as pastas do tema ele vigia e recarrega.
ICONES="$HOME/.local/share/icons/hicolor"
mkdir -p "$ICONES/256x256/apps"
cp "$DEST/lib/chaleira.png" "$ICONES/256x256/apps/chaleira.png"
touch "$ICONES"
if [ -f "$ICONES/index.theme" ] && command -v gtk-update-icon-cache >/dev/null; then
    gtk-update-icon-cache -q "$ICONES" || true
fi

mkdir -p "$HOME/.config/autostart" "$HOME/.local/share/applications"
cat > "$HOME/.config/autostart/chaleira.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=Chaleira
Comment=Estado das sessões do Claude Code; apita quando terminam
Exec=$LAUNCHER --background
Icon=chaleira
StartupWMClass=chaleira-App
Terminal=false
X-GNOME-Autostart-enabled=true
X-GNOME-Autostart-Delay=5
EOF
cat > "$HOME/.local/share/applications/chaleira.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=Chaleira
Comment=Estado das sessões do Claude Code; apita quando terminam
Exec=$LAUNCHER
Icon=chaleira
# O Java usa a classe principal (chaleira.App) como WM_CLASS da janela; sem isto, a dock
# mostra "chaleira-App" com um ícone genérico em vez de ligar a janela a este atalho.
StartupWMClass=chaleira-App
Terminal=false
Categories=Utility;
Keywords=claude;chaleira;pet;mascote;
EOF

echo "==> Hooks do Claude Code (é por eles que a Chaleira sabe o estado das sessões)"
CONFIG="$BASE/hooks/configurar_hooks.py"
set +e
python3 "$CONFIG" "$HOOK"
SITUACAO=$?
set -e
if [ "$SITUACAO" = 1 ]; then
    if confirmar "Aplicar essas mudanças no ~/.claude/settings.json?"; then
        python3 "$CONFIG" "$HOOK" --aplicar
    else
        echo "    Hooks não configurados: a Chaleira não vai saber o estado das sessões."
        echo "    Para configurar depois: python3 $CONFIG $HOOK --aplicar"
    fi
elif [ "$SITUACAO" = 2 ]; then
    echo "    Corrija o ~/.claude/settings.json e rode de novo: python3 $CONFIG $HOOK --aplicar"
fi

EXT_UUID="chaleira-focus@chaleira"
EXT_SRC="$ORIGEM/gnome-extension/$EXT_UUID"
EXT_DEST="$HOME/.local/share/gnome-shell/extensions/$EXT_UUID"

# Marca a extensão como ativa nas configurações do GNOME; vale a partir do próximo login.
marcar_extensao_ativa() {
    local atual novo
    atual=$(gsettings get org.gnome.shell enabled-extensions)
    novo=$(python3 -c '
import ast, sys
lista = ast.literal_eval(sys.argv[1].replace("@as ", ""))
if sys.argv[2] not in lista:
    lista.append(sys.argv[2])
print(str(lista))' "$atual" "$EXT_UUID")
    gsettings set org.gnome.shell enabled-extensions "$novo"
}

instalar_extensao() {
    if ! command -v gnome-extensions >/dev/null || ! command -v gsettings >/dev/null; then
        echo "    GNOME não encontrado: o clique para ir até a sessão não vai funcionar."
        return
    fi
    if [ -d "$EXT_DEST" ] && diff -rq "$EXT_SRC" "$EXT_DEST" >/dev/null; then
        echo "    Extensão já instalada e atualizada."
    else
        echo "    Para o clique numa sessão do painel trazer a janela do IDE, a Chaleira precisa de uma"
        echo "    pequena extensão do GNOME (gnome-extension/$EXT_UUID)."
        if ! confirmar "Instalar a extensão?"; then
            echo "    Extensão não instalada. O resto da Chaleira funciona normalmente."
            return
        fi
        rm -rf "$EXT_DEST"
        mkdir -p "$(dirname "$EXT_DEST")"
        cp -r "$EXT_SRC" "$EXT_DEST"
        PRECISA_RELOGIN=1
    fi
    # Se o GNOME já conhece a extensão, ativa na hora; senão (extensão nova, no Wayland),
    # deixa marcada para ativar no próximo login.
    gnome-extensions enable "$EXT_UUID" 2>/dev/null || marcar_extensao_ativa
    if [ "$(gsettings get org.gnome.shell disable-user-extensions)" = "true" ]; then
        echo "    Atenção: as extensões de usuário estão desligadas no GNOME. Ligue no app Extensões."
    fi
}

echo "==> Extensão do GNOME (ir para a sessão)"
instalar_extensao

echo
echo "Pronto. Para abrir agora: Super -> \"Chaleira\" (ou gio launch ~/.local/share/applications/chaleira.desktop)."
echo "No próximo login ela sobe escondida e aparece quando o IntelliJ ou o VS Code abrir."
echo "Sessões do Claude Code que já estavam abertas só aparecem depois de reabertas."
if [ "$PRECISA_RELOGIN" = 1 ]; then
    echo "A extensão do GNOME foi instalada ou atualizada: saia e entre de novo na sessão para ela valer."
fi
