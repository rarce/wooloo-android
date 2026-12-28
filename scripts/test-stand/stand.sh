#!/bin/bash
# A test machine for the app: herdr-core (core) or classic herdr (classic), with real Claude Code on a stubbed model API.
#   stand.sh build                      the image; needs bin/hc and bin/herdr (README.md)
#   stand.sh core|classic start [port]  a fresh container on 127.0.0.1 (default 32991 and 32992)
#   stand.sh core|classic ask KIND      bring up a prompt: bash edit fetch notebook single multi
#   stand.sh core|classic screen        the end of the agent's screen
#   stand.sh core|classic ran           whether the bash prompt's command ran
#   stand.sh core run quiz|flip         a scripted agent, see quiz.py and flip.py; its log: stand.sh core log quiz|flip
#   stand.sh core run image             draws an image for each Enter, see image.py
#   stand.sh core|classic stop
IMG=wooloo-test-stand; D=$(cd "$(dirname "$0")" && pwd)
usage() { sed -n 2,10p "$0"; exit 1; }
[ "$1" = build ] && exec docker build -t $IMG "$D"
M=$1; C=$IMG-$M
u() { docker exec -u tester -e LANG=C.UTF-8 -e HC_SESSION=qa -w /tmp "$C" "$@"; }
case "$M" in
core) PORT=32991; SESSION=qa
  screen() { u hc read --lines 0 ask; }; message() { u hc keys ask esc >/dev/null; sleep .4; u hc send ask "$1" >/dev/null; };;
classic) PORT=32992; SESSION=cl
  screen() { u herdr --session cl pane read w1:p1; }; message() { u herdr --session cl pane send-keys w1:p1 esc >/dev/null; sleep .4; u herdr --session cl pane run w1:p1 "$1" >/dev/null; };;
*) usage;;
esac
waitfor() { for _ in $(seq 30); do sleep 1; screen 2>/dev/null | grep -qE "$1" && return; done; echo "timed out waiting for: $1" >&2; return 1; }
case "$2" in
start) P=${3:-$PORT}
  docker container inspect "$C" >/dev/null 2>&1 && { echo "$C is there already: stand.sh $M stop" >&2; exit 1; }
  docker run -d --name "$C" --cpus 2 -p "127.0.0.1:$P:22" $IMG >/dev/null || { docker rm "$C" >/dev/null 2>&1; exit 1; }
  docker exec -d -u tester "$C" python3 /opt/stand/mock.py
  if [ "$M" = core ]; then
    # The app takes a machine with both for a choice between them: leave the one under test.
    docker exec "$C" mv /usr/local/bin/herdr /usr/local/bin/herdr-classic
    u hc run --bg --name ask --keep /home/tester/run-claude.sh --permission-mode default >/dev/null
  else
    docker exec "$C" mv /usr/local/bin/hc /usr/local/bin/hc-core
    docker exec -d -u tester -e LANG=C.UTF-8 -e TERM=xterm-256color -w /home/tester "$C" script -qfc "stty cols 120 rows 40; herdr --session cl" /dev/null
    sleep 3; u herdr --session cl pane run w1:p1 "/home/tester/run-claude.sh --permission-mode default" >/dev/null
  fi
  waitfor "manual mode on" || { echo "left running to look at; then: stand.sh $M stop" >&2; exit 1; }
  docker exec "$C" ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub
  echo "herdroid://add-host?host=10.0.2.2&port=$P&user=tester&session=$SESSION&label=$M  password tester-local";;
ask) case "$3" in bash|edit|fetch|notebook|single|multi) ;; *) usage;; esac
  # The old prompt must be gone first, or it would pass for the new one.
  u rm -f /tmp/asked.log; K=$(u python3 /opt/stand/ask.py "$3") || exit 1; message "$K"
  for _ in $(seq 20); do u grep -qs "${K#GOTOOL }" /tmp/asked.log && break; sleep .5; done
  u grep -qs "${K#GOTOOL }" /tmp/asked.log || { echo "Claude did not get the message" >&2; exit 1; }
  waitfor "Do you want to|❯ 1\.";;
screen) screen | grep -v '^ *$' | tail -20;;
ran) u sh -c 'test -e ~/marker && echo "the command ran" || echo "it did not run"';;
run) [ "$M" = core ] && [ -n "$3" ] || usage; u hc run --bg --name "$3" python3 "/opt/stand/$3.py";;
log) u cat "/tmp/$3.log";;
stop) docker stop -t 2 "$C" >/dev/null; docker rm "$C";;
*) usage;;
esac
