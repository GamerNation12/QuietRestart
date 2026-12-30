#!/bin/bash
root=$PWD; mkdir -p ../rec/out ../rec/server; rec=$(cd ../rec && pwd); out=$rec/out
export LIBGL_ALWAYS_SOFTWARE=1 ALSOFT_DRIVERS=null
Xvfb :7 -screen 0 1280x720x24 >/dev/null 2>&1 & Xvfb :8 -screen 0 640x480x24 >/dev/null 2>&1 & sleep 2
cd $rec/server; v=1.20.1-47.4.32; log=$out/server.log
curl -sfLO https://maven.minecraftforge.net/net/minecraftforge/forge/$v/forge-$v-installer.jar || exit 1
java -jar forge-$v-installer.jar --installServer >/dev/null 2>&1 || exit 1
echo eula=true > eula.txt; mkdir mods; cp $root/build/libs/quietrestart-*.jar mods/
printf 'online-mode=false\nview-distance=8\nspawn-monsters=false\ngamemode=creative\nspawn-protection=0\ndifficulty=peaceful\nlevel-seed=12\n' > server.properties
mkfifo in; java -Xmx2G @libraries/net/minecraftforge/forge/$v/unix_args.txt nogui <in >$log 2>&1 & exec 3>in
say() { echo "$1" >&3; sleep ${2:-1}; }
wait_for() { for _ in $(seq $2); do grep -qE "$1" $log && return 0; sleep 1; done; echo "never: $1"; return 1; }
wait_for 'Done \(' 300 || exit 1
for c in 'gamerule doDaylightCycle false' 'gamerule doWeatherCycle false' 'gamerule announceAdvancements false' 'gamerule sendCommandFeedback false' 'gamerule doMobSpawning false' 'weather clear' 'time set 1500' 'locate biome minecraft:cherry_grove'; do say "$c"; done
wait_for 'nearest.*cherry_grove' 90
read x z < <(grep -oE 'cherry_grove.* is at \[[^]]*\]' $log | grep -oE '\[-?[0-9]+, [^,]+, -?[0-9]+\]' | tr -d '[],' | awk '{print $1,$3}')
echo "grove $x $z"
client() { # name, display, distance, width, height, fps
  if [ $1 = GamerNation12 ]; then d=$root; else d=$rec/$1; git -C $root worktree add -q --detach $d; fi
  cd $d; mkdir -p run
  printf "onboardAccessibility:false\nskipMultiplayerWarning:true\njoinedFirstServer:true\nguiScale:$7\ntutorialStep:none\npauseOnLostFocus:false\nrenderDistance:$3\nsimulationDistance:5\nmaxFps:$6\nsoundCategory_master:0.0\nnarrator:0\nfov:-0.2\nbobView:false\n" > run/options.txt
  sed -i "s/^        client {/        client {\n            args '--username', '$1', '--quickPlayMultiplayer', 'localhost:25565', '--width', '$4', '--height', '$5'/" build.gradle
  DISPLAY=:$2 java -cp gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain --no-configure-on-demand runClient --console=plain >$rec/$1.log 2>&1 &
  wait_for "$1 joined the game" 300 || { tail -40 $rec/$1.log; exit 1; }
}
client Steve 8 2 320 240 5 1; client Alex 8 2 320 240 5 1; client GamerNation12 7 8 1280 720 30 3
export DISPLAY=:7
say 'op GamerNation12'; say 'gamemode spectator Steve'; say 'gamemode spectator Alex'
sleep 10; xdotool windowfocus $(xdotool search --name Minecraft | tail -1)
# A few places to choose from
xdotool key F5; sleep .5; xdotool key F5; xdotool key F1
n=0; for dx in 0 40 -40 80; do for yaw in 0 180; do n=$((n+1))
  say "spreadplayers $((x+dx)) $((z+dx/2)) 0 6 under 200 false GamerNation12" 1
  [ $n = 1 ] && sleep 15
  say "execute as GamerNation12 at @s run tp @s ~ ~ ~ $yaw 0" 7
  import -window root -quality 85 $out/place-$n.jpg
  say "data get entity GamerNation12 Pos" 1
done; done
best=${BEST:-1}; grep 'GamerNation12 has the following' $log > $out/places.txt
pos=$(sed -n "${best}p" $out/places.txt | grep -oE '\[[^]]*\]' | tail -1 | tr -d '[]d,'); yaw=$(( (best+1)%2 * 180 ))
say "tp GamerNation12 $pos $yaw 0" 8; xdotool key F1; sleep 1

cx=640; cy=600; xdotool mousemove $cx $cy
glide() { tx=$(($1*3)); ty=$(($2*3)); for i in 1 2 3 4 5 6 7 8 9 10; do xdotool mousemove $((cx+(tx-cx)*i/10)) $((cy+(ty-cy)*i/10)); sleep .035; done; cx=$tx; cy=$ty; sleep .25; }
click() { glide $1 $2; xdotool mousedown 1; sleep .08; xdotool mouseup 1; sleep .3; }
shot() { import -window root $out/$1.png; }
mark() { echo "$(date +%s.%N) $1" >> $out/marks.txt; }
say 'execute as Alex run qr vote' 1; sleep 1; shot hud; say 'qr cancel' 14
xdotool key F3+d; sleep 1
mark start; ffmpeg -loglevel error -f x11grab -draw_mouse 1 -framerate 20 -video_size 1280x720 -i :7 -c:v libx264 -preset ultrafast -crf 12 -pix_fmt yuv420p $out/tour.mp4 </dev/null & ff=$!
sleep 2.5
echo 'execute as Alex run qr vote' >&3; sleep 3; mark hud
xdotool key k; cx=640; cy=360; sleep 2.2; shot screen; mark screen
click 213 146; sleep 4; mark passed
click 267 188; sleep 1.5; mark cancelled
for t in 321 333 345 309; do click $t 24; glide $t 34; sleep .8; shot theme-$t; done; mark themes
click 332 169; sleep 2.2; shot settings-server; mark server
click 290 39; sleep 1.5; mark web
click 284 82; xdotool key ctrl+a; sleep .2; xdotool type --delay 110 8090; sleep .4
click 264 104; xdotool type --delay 80 'my-secret-token'; sleep .8; click 213 219; sleep 1.6; glide 200 235; shot settings-web; mark saved
click 319 19; sleep 1
click 70 188; sleep .5; xdotool mousedown 1; sleep .08; xdotool mouseup 1; sleep 3.5; mark scheduled
xdotool key k; sleep 5; shot urgent; mark end
kill -INT $ff; wait $ff
say stop 5; grep -hE 'at com.quietrestart' $rec/*.log | head; ls -la $out; exit 0
