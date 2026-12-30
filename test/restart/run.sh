#!/bin/bash
# Restarts a stand-in server twice inside a container set up like a game host's.
# Usage: run.sh <mod jar> <jna jar>
set -u
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d); mkdir "$work/cls"; cp "$2" "$work/jna.jar"
javac --release 17 -cp "$1" -d "$work/cls" "$here/com/quietrestart/RestartHarness.java" || exit 1
(cd "$work/cls" && unzip -qo "$1" 'com/quietrestart/ServerRelaunch*' 'com/quietrestart/InPlaceRestart*' 'com/quietrestart/ConsoleRelay*' 'com/quietrestart/MemoryTrim*')
chmod -R a+rwX "$work"; mkfifo "$work/in"; log=$work/log; name=restart-test-$$

docker run -i --name $name --user 1000:1000 --read-only --tmpfs /tmp:exec --cap-drop ALL \
  --security-opt no-new-privileges -m 700m --memory-swap 700m -v "$work:/home/container" -w /home/container \
  -e HOME=/home/container -e JAVA_TOOL_OPTIONS=-Dfrom.env=1 eclipse-temurin:17-jre \
  java -Xmx400M '-Dtricky=a "b" c\d' -cp cls:jna.jar com.quietrestart.RestartHarness nogui <"$work/in" >"$log" 2>&1 &
exec 3>"$work/in"

fail() { echo "FAILED: $1"; cat "$log"; docker rm -f $name >/dev/null 2>&1; exit 1; }
await() { for _ in $(seq "${2:-40}"); do grep -qF "$1" "$log" && return; sleep 1; done; fail "never saw: $1"; }

await 'Done run1 pid=1' 120
echo hello >&3; await 'run1 got hello'
for next in 2 3; do
  echo restart >&3; await "Done run$next pid=1"
  echo "hello $next" >&3; await "run$next got hello $next"
done
[ "$(docker inspect -f '{{.State.Running}} {{.RestartCount}}' $name)" = "true 0" ] || fail "the container closed"
[ "$(grep -o 'args=.*' "$log" | sort -u | wc -l)" = 1 ] || fail "the arguments changed"
echo stop >&3
code=$(timeout 30 docker wait $name) || fail "stop did not close it"
[ "$code" = 0 ] || fail "exit code $code"
cat "$log"; docker rm $name >/dev/null

# "Restart through host": Docker brings it back here, like a panel does after a crash.
rm "$work"/run[0-9]*
docker run -d --name $name --restart on-failure:3 --user 1000:1000 --read-only --tmpfs /tmp:exec --cap-drop ALL \
  --security-opt no-new-privileges -m 700m --memory-swap 700m -v "$work:/home/container" -w /home/container \
  -e HOME=/home/container eclipse-temurin:17-jre \
  java -Xmx400M -cp cls:jna.jar com.quietrestart.RestartHarness host >/dev/null
for _ in $(seq 60); do docker logs $name >"$log" 2>&1; grep -q 'Done run2' "$log" && break; sleep 1; done
grep -q 'Done run2 pid=1' "$log" || fail "the host did not start it again"
[ "$(docker inspect -f '{{.State.Running}} {{.RestartCount}}' $name)" = "true 1" ] || fail "expected one new start by the host"
cat "$log"; docker rm -f $name >/dev/null
echo "PASSED: closed and started once by the host"
echo "PASSED: two restarts, same process, console, arguments and container"
