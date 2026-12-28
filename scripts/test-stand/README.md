# Test stand

A machine to test the app against: herdr-core or classic herdr in a container, with real Claude Code talking to a
stubbed model API (`mock.py`). No account, no real key and no network are needed once the image is built. The
container listens on 127.0.0.1 only; the user is `tester`, the password `tester-local`.

`bin/` is ignored by git. Put there the Linux builds, for the architecture that Docker runs, of `hc` (0.1.23) and
`herdr` (0.9.3), then:

```bash
scripts/test-stand/stand.sh build
scripts/test-stand/stand.sh core start      # prints a link that fills in the machine on an emulator
scripts/test-stand/stand.sh core ask bash   # a permission prompt; then answer it in the app
scripts/test-stand/stand.sh core ran        # did the command run?
scripts/test-stand/stand.sh core stop
```

Turn the emulator's Wi-Fi off first (`adb shell svc wifi disable`, afterwards `enable`): the simulated Wi-Fi can drop
everything for about 20 s at a time, which looks like a fault in the app.

`classic` instead of `core` for classic herdr. Two scripted agents, on `core` only, for races, started with
`stand.sh core run quiz` or `flip`:

- `quiz.py` asks a new question after each answer, or for each line added to `/tmp/quiz.cmd`.
- `flip.py` shows a "(y/n)" question, or none, for each `blocked` or `idle` line added to `/tmp/flip.cmd`.

`stand.sh core run image` starts `image.py`, which draws an image in a box for each Enter typed in its terminal.

Both agents log what reaches them, with times: `stand.sh core log quiz`.
