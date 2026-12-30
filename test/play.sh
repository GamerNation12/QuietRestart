#!/bin/bash
# Plays through the web settings with a production server and a real client window.
root=$PWD; work=$root/../play; mkdir -p "$work"; fails=0
jar=$(ls $root/build/libs/quietrestart-*.jar | head -1)
export DISPLAY=:7 LIBGL_ALWAYS_SOFTWARE=1 ALSOFT_DRIVERS=null
Xvfb :7 -screen 0 854x480x24 >/dev/null 2>&1 & sleep 2
ok()   { echo "PASS $1"; }
bad()  { echo "FAIL $1"; fails=$((fails+1)); }
check(){ if [ "$2" = "$3" ]; then ok "$1"; else bad "$1: wanted '$3', got '$2'"; fi; }
code() { curl -s -o /dev/null -m 5 -w '%{http_code}' "$@"; }
shot() { sleep 1; import -window root "$work/$1.png"; convert "$work/$1.png" -quality 60 "$work/$1.jpg"; echo "SHOT $1 $(base64 -w0 "$work/$1.jpg")"; }
wait_for() { for _ in $(seq "$3"); do grep -qE "$2" "$1" 2>/dev/null && return 0; sleep 1; done; return 1; }

mkdir "$work/server"; cd "$work/server"
v=1.20.1-47.4.32
curl -sfLO https://maven.minecraftforge.net/net/minecraftforge/forge/$v/forge-$v-installer.jar || exit 1
java -jar forge-$v-installer.jar --installServer >/dev/null 2>&1 || exit 1
echo eula=true > eula.txt
printf 'online-mode=false\nlevel-type=minecraft\\:flat\nview-distance=3\nsimulation-distance=3\nspawn-protection=0\nspawn-monsters=false\ngamemode=creative\n' > server.properties
mkdir mods
start_server() { # jar, then environment
  rm -f mods/*.jar; cp "$1" mods/; shift
  rm -f in; mkfifo in; log=$work/server-$((++n)).log
  env "$@" java -Xmx1500M @libraries/net/minecraftforge/forge/$v/unix_args.txt nogui <in >"$log" 2>&1 & spid=$!
  exec 3>in
  if wait_for "$log" 'Done \(' 240; then ok "server $n starts"; else bad "server $n starts"; tail -60 "$log"; exit 1; fi
  sleep 2
}
stop_server() { echo stop >&3; for _ in $(seq 40); do kill -0 $spid 2>/dev/null || break; sleep 1; done; exec 3>&-; kill -9 $spid 2>/dev/null; wait $spid 2>/dev/null; }

start_client() { # source folder
  cd "$1"; mkdir -p run
  printf 'onboardAccessibility:false\nskipMultiplayerWarning:true\njoinedFirstServer:true\nguiScale:2\ntutorialStep:none\npauseOnLostFocus:false\nrenderDistance:2\nmaxFps:30\nsoundCategory_master:0.0\nnarrator:0\n' > run/options.txt
  grep -q quickPlay build.gradle || sed -i "s/^        client {/        client {\n            args '--quickPlayMultiplayer', 'localhost:25565', '--width', '854', '--height', '480'/" build.gradle
  clog=$work/client-$((++m)).log
  java -cp gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain --no-configure-on-demand runClient --console=plain >"$clog" 2>&1 & gpid=$!
  joins=$(grep -c 'joined the game' "$log")
  for _ in $(seq 400); do [ "$(grep -c 'joined the game' "$log")" -gt "$joins" ] && break; kill -0 $gpid 2>/dev/null || break; sleep 1; done
  if [ "$(grep -c 'joined the game' "$log")" -gt "$joins" ]; then ok "client $m joins"; else bad "client $m joins"; shot nojoin; grep -v DEBUG "$clog" | tail -60; tail -20 "$log"; exit 1; fi
  sleep 12; echo 'op Dev' >&3; sleep 2
  win=$(xdotool search --name 'Minecraft' | tail -1); xdotool windowfocus $win; sleep 1; cd "$work/server"
}
stop_client() { pkill -9 -f 'userdev|forgeclientuserdev|GradleStart|BootstrapLauncher.*forgeclient'; sleep 3; }
click(){ xdotool mousemove $(($1*2)) $(($2*2)); sleep .3; xdotool mousedown 1; sleep .1; xdotool mouseup 1; sleep .5; }
text() { xdotool type --delay 80 "$1"; sleep .5; }
clear_box() { xdotool key ctrl+a; sleep .2; xdotool key BackSpace; sleep .2; }
save() { click 213 219; sleep 2; }
settings() { xdotool key t; sleep 1; text '/qr settings'; xdotool key Return; sleep 3; }
U=http://localhost

start_server "$jar"
check "console on 8080 by default" "$(code $U:8080/api/status)" 200
check "scheduling without a token refused" "$(code -XPOST "$U:8080/api/force?seconds=300")" 403
start_client "$root"
settings; shot 01-server-tab
click 290 39; shot 02-web-tab
click 284 82; clear_box; text 8090
click 264 104; text 'TestToken123'; shot 03-typed
save; shot 04-saved
check "console moved to 8090" "$(code $U:8090/api/status)" 200
check "8080 closed" "$(code $U:8080/api/status)" 000
check "wrong token refused" "$(code -XPOST -H 'X-Admin-Token: nope12345' "$U:8090/api/force?seconds=300")" 403
check "right token schedules" "$(code -XPOST -H 'X-Admin-Token: TestToken123' "$U:8090/api/force?seconds=300")" 200
check "right token cancels" "$(code -XPOST -H 'X-Admin-Token: TestToken123' "$U:8090/api/cancel")" 200
grep -q TestToken123 "$log" && bad "token shows in server log" || ok "token not in server log"
click 284 82; clear_box; text 25565; save; shot 05-port-in-use
check "token kept after a failed port" "$(code -XPOST -H 'X-Admin-Token: TestToken123' "$U:8090/api/cancel")" 200
sleep 3; check "token still in the config" "$(grep -c 'TestToken123' config/quietrestart-common.toml)" 1
for p in 8091 8092 8093 8094 8095 8096 8090; do click 284 82; clear_box; text $p; save
  check "moved to $p" "$(code $U:$p/api/status)" 200
  check "token works on $p" "$(code -XPOST -H 'X-Admin-Token: TestToken123' "$U:$p/api/cancel")" 200
done; sleep 3; shot 05b-after-moves
check "config complete after many changes" "$(grep -cE '^\s*(requiredPercent = 60|windowSeconds = 60|countdownSeconds = 30|afterSeconds = 300|adminToken = "TestToken123")' config/quietrestart-common.toml)" 5
check "old port kept when new one is taken" "$(code $U:8090/api/status)" 200
grep -E 'port|enabled|adminToken' config/quietrestart-common.toml | sed 's/TestToken123/<token>/'
check "config kept 8090" "$(grep -cE 'port = 8090' config/quietrestart-common.toml)" 1
click 284 82; clear_box; text 70000; shot 06-bad-port; save
check "invalid port not saved" "$(grep -cE 'port = 8090' config/quietrestart-common.toml)" 1
click 284 82; clear_box; text 8090
click 264 104; text 'short'; shot 07-short-token; clear_box
click 284 60; save; check "console turned off" "$(code $U:8090/api/status)" 000
click 284 60; save; check "console turned on again" "$(code $U:8090/api/status)" 200
click 264 126; shot 08-removing; save; shot 09-removed
check "removed token refused" "$(code -XPOST -H 'X-Admin-Token: TestToken123' "$U:8090/api/force?seconds=300")" 403
click 211 39; click 284 111; shot 10-server-tab-edit; save
check "server tab still saves" "$(grep -c 'enabled = false' config/quietrestart-common.toml)" 1
xdotool key Escape; sleep 1; shot 11-back-in-game
grep -hE 'Exception|Error|at com.quietrestart' "$clog" "$log" | grep -iE 'com.quietrestart|\[QuietRestart' && bad "errors in the logs" || ok "no QuietRestart errors in the logs"
stop_client
stop_server

start_server "$jar" QUIETRESTART_WEB_PORT=8085
check "port set in the game survives a restart" "$(code $U:8090/api/status)" 200
stop_server
rm config/quietrestart-common.toml
start_server "$jar" QUIETRESTART_WEB_PORT=8085 QUIETRESTART_ADMIN_TOKEN=OutsideToken1
check "environment port still works" "$(code $U:8085/api/status)" 200
check "environment token still works" "$(code -XPOST -H 'X-Admin-Token: OutsideToken1' "$U:8085/api/force?seconds=300")" 200
code -XPOST -H 'X-Admin-Token: OutsideToken1' $U:8085/api/cancel >/dev/null

# Players who haven't updated yet, on an updated server
git -C "$root" fetch -q --depth 1 origin main && git -C "$root" worktree add -q "$work/old" FETCH_HEAD
start_client "$work/old"
settings; shot 12-old-client; click 284 111; save
check "1.5.10 player can still change settings" "$(sed -n '/emptyServer/,/^$/p' config/quietrestart-common.toml | grep -c 'enabled = false')" 1
check "and leaves the console alone" "$(code $U:8085/api/status)" 200
stop_client; stop_server

# An updated player on a server that hasn't updated yet
gh release download v1.5.10 -R GamerNation12/QuietRestart -p 'quietrestart-*.jar' -D "$work/oldjar"
start_server "$work"/oldjar/*.jar
start_client "$root"
settings; click 290 39; shot 13-old-server
stop_client; stop_server
echo "RESULT: $fails failed"; [ $fails = 0 ]
