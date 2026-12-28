# The image of stand.sh: hc and classic herdr with Claude Code on a stubbed model API, reachable over SSH.
FROM node:22.23.4-bookworm-slim
RUN apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq python3 procps openssh-server >/dev/null && rm -rf /var/lib/apt/lists/*
RUN npm i -g @anthropic-ai/claude-code@2.1.357 >/dev/null && useradd -m -s /bin/bash tester && echo tester:tester-local | chpasswd && mkdir -p /run/sshd
COPY --chmod=755 bin/hc bin/herdr /usr/local/bin/
COPY --chown=tester:tester --chmod=755 run-claude.sh /home/tester/run-claude.sh
COPY --chown=tester:tester --chmod=600 claude.json /home/tester/.claude.json
COPY mock.py ask.py quiz.py flip.py image.py /opt/stand/
RUN install -d -o tester -g tester /home/tester/proj /home/tester/.claude
CMD ["/usr/sbin/sshd", "-D", "-e"]
