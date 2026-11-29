// Extensão mínima da Chaleira: oferece no D-Bus um comando para focar uma janela pelo título.
//
// No Wayland, o GNOME não deixa um programa de fora focar a janela de outro. Uma extensão roda
// dentro do próprio GNOME, então pode. A Chaleira chama:
//
//   gdbus call --session --dest org.gnome.Shell --object-path /org/chaleira/Focus \
//     --method org.chaleira.Focus.ActivateByTitle '^meu-projeto(\s.*)?$'
//
// e recebe (true,) se achou e focou uma janela cujo título casa com a expressão regular.
// Formato de extensão do GNOME 45 em diante (módulos ES).

import Gio from 'gi://Gio';
import {Extension} from 'resource:///org/gnome/shell/extensions/extension.js';
import * as Main from 'resource:///org/gnome/shell/ui/main.js';

const IFACE = `
<node>
  <interface name="org.chaleira.Focus">
    <method name="ActivateByTitle">
      <arg type="s" direction="in" name="pattern"/>
      <arg type="b" direction="out" name="found"/>
    </method>
  </interface>
</node>`;

export default class ChaleiraFocus extends Extension {
    enable() {
        this._dbus = Gio.DBusExportedObject.wrapJSObject(IFACE, new FocusService());
        this._dbus.export(Gio.DBus.session, '/org/chaleira/Focus');
    }

    disable() {
        this._dbus?.unexport();
        this._dbus = null;
    }
}

class FocusService {
    /** Foca (e restaura, se minimizada) a primeira janela cujo título casa com o padrão. */
    ActivateByTitle(pattern) {
        let re;
        try {
            re = new RegExp(pattern);
        } catch (e) {
            return false;
        }
        const win = global.get_window_actors()
            .map(actor => actor.meta_window)
            .find(w => re.test(w.get_title() ?? ''));
        if (!win)
            return false;
        Main.activateWindow(win);
        return true;
    }
}
