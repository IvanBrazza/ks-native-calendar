#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
mkdir -p "$T/classes"
if [[ $# -gt 0 ]]; then
  javac --release 8 -cp "$1" -d "$T/classes" src/calendar/ks/*.java tests/CalendarTest.java
  java -cp "$T/classes:$1" calendar.ks.CalendarTest
else
mkdir -p "$T/me/jxl/kiosk/plugins"
cat > "$T/me/jxl/kiosk/plugins/KioskPlugin.java" <<'JAVA'
package me.jxl.kiosk.plugins;
import java.util.Map;
public interface KioskPlugin {
 void start(PluginHost host,Map<String,Object> settings) throws Exception;
 void configure(Map<String,Object> settings) throws Exception;
 void execute(String command,Map<String,Object> arguments) throws Exception;
 void onEvent(String event,Map<String,Object> payload) throws Exception;
 void stop() throws Exception;
}
JAVA
cat > "$T/me/jxl/kiosk/plugins/PluginHost.java" <<'JAVA'
package me.jxl.kiosk.plugins;
import java.util.Map;
public interface PluginHost {
 interface CommandCallback { void onResult(boolean ok,Object data,String error); }
 void subscribe(String event);
 void executeCommand(String command,Map<String,Object> arguments,CommandCallback cb);
 void haCall(Map<String,Object> message,CommandCallback cb);
 void publishCardData(String key,Map<String,Object> data);
 void status(String message,boolean error);
 void log(String message);
}
JAVA
javac --release 8 -d "$T/classes" "$T"/me/jxl/kiosk/plugins/*.java src/calendar/ks/*.java tests/CalendarTest.java
java -cp "$T/classes" calendar.ks.CalendarTest
fi
python3 - <<'PY'
import json,pathlib
m=json.loads(pathlib.Path('kiosk-satellite-plugin.json').read_text())
assert m['entryClass']=='calendar.ks.CalendarPlugin'
for card in m['dashboard']['cards']:
 p=pathlib.Path('assets')/card['template']; assert p.exists() and p.stat().st_size < 65536
 t=json.loads(p.read_text()); assert t['type']=='column'
day=json.loads(pathlib.Path('assets/cards/day.json').read_text())
vector=day['children'][0]
assert 'view_box' not in vector, 'The renderer must use card pixels without stretching the canvas.'
for collection in ('allDay', 'blocks'):
 repeat=next(op for op in day['children'][0]['ops'] if op.get('items')==f'=data.calendar.day.{collection} ?? []')
 group=next(op for op in repeat['ops'] if op['type']=='group')
 assert group['clip']=='=item', 'The renderer evaluates the clip map as one expression.'
 assert group['scale']=='=box.w/1000' and group['origin']=='=[item.x, item.y]'
 assert group['translate']=='=[item.x*(box.w/1000-1), item.y*(box.h/1300-1)]'
 rect=next(op for op in repeat['ops'] if op['type']=='rect')
 assert rect['w']=='=item.w*box.w/1000' and rect['h']=='=item.h*box.h/1300'
 for label in group['ops']:
  assert label['size'].endswith('/(box.w/1000)'), 'Label sizes use card pixels inside the scaled clip.'
  assert label['fill']=='skin.text'
print('Manifest, card templates and Day label clipping bindings validated.')
PY
