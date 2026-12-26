# jin web companion - NEO App service image.
# Build context: this server/ directory (set "root directory" to server/
# in the NEO App Dockerfile settings).
FROM python:3.12-slim

WORKDIR /srv/jin

COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

# The RPC server comes from the senyap fork's release, not a wheel: same URL and
# hash as tools/fetch-rpc-server.sh, done in python so the slim image needs no
# curl. A changed binary fails the build.
RUN python - <<'INNER'
import hashlib, os, urllib.request
url = "https://github.com/irvan-putra/senyap/releases/download/rpc-server-musl-20261124-1232/deltachat-rpc-server"
sha = "68f683d158dd07ef8bb3be4c07f4796b33e7a08081881847c04952cf8a824bb8"
data = urllib.request.urlopen(url, timeout=180).read()
if hashlib.sha256(data).hexdigest() != sha:
    raise SystemExit("senyap rpc-server hash mismatch")
open("/usr/local/bin/deltachat-rpc-server", "wb").write(data)
os.chmod("/usr/local/bin/deltachat-rpc-server", 0o755)
INNER

COPY app ./app
COPY tests ./tests

RUN useradd -r -u 10001 -m jin && mkdir -p /work && chown jin:jin /work \
  && chown -R jin:jin /srv/jin
USER jin

# The no-network unit tests gate every image build. They must run as the
# runtime user: as root, read-only-directory failure-injection tests
# (test_bundle.test_commit_failure_restores) silently cannot fail.
RUN cd /srv/jin && python -m unittest discover -s tests -v

ENV PORT=8080 \
    JIN_WORK_DIR=/work

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD python -c "import os,urllib.request;urllib.request.urlopen('http://127.0.0.1:'+os.environ.get('PORT','8080')+'/healthz',timeout=4)"

ENTRYPOINT ["python", "app/start.py"]
