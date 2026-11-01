#!/usr/bin/env python3
"""Start only this task's cached Seafile fixture; never print credentials or download images."""
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

PREFIX = "codex-unified-storage-stage2-seafile"
PRIVATE = Path("/home/webb/.cache/codex-remote/unified-storage-stage2/private")
CONFIG = PRIVATE / "seafile.json"
IMAGES = ["docker.io/seafileltd/seafile-mc:13.0-latest", "docker.io/library/mariadb:10.11", "docker.io/library/redis:7-alpine"]
LABEL = ["--label", "io.folderspan.codex.task=add-unified-storage", "--label", "io.folderspan.codex.stage=stage2"]
os.umask(0o077)

def podman(*args, check=True):
    return subprocess.run(["podman", *args], check=check, capture_output=True, text=True)

def private_file(path, text):
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as output:
        output.write(text)

def start():
    PRIVATE.mkdir(mode=0o700, parents=True, exist_ok=True)
    if CONFIG.exists():
        raise RuntimeError("This task already has a private Seafile configuration; inspect its resources before starting again")
    for image in IMAGES:
        podman("image", "exists", image)
    for name in [PREFIX, PREFIX + "-db", PREFIX + "-redis"]:
        if podman("container", "exists", name, check=False).returncode == 0:
            raise RuntimeError("This task's container name already exists")
    if podman("network", "exists", PREFIX, check=False).returncode == 0:
        raise RuntimeError("This task's network already exists")
    for suffix in ["data", "db", "redis"]:
        if podman("volume", "exists", PREFIX + "-" + suffix, check=False).returncode == 0:
            raise RuntimeError("This task's volume already exists")
    with socket.socket() as candidate:
        candidate.bind(("127.0.0.1", 0))
        port = candidate.getsockname()[1]
    config = {
        "url": "http://127.0.0.1:" + str(port),
        "username": "stage2admin@example.test", "password": secrets.token_urlsafe(32),
        "recipientLogin": "stage2receiver@example.test", "recipientPassword": secrets.token_urlsafe(32),
        "mysqlRootPassword": secrets.token_urlsafe(32), "mysqlPassword": secrets.token_urlsafe(32),
        "redisPassword": secrets.token_urlsafe(32), "jwtKey": secrets.token_urlsafe(48),
        "containers": [PREFIX, PREFIX + "-db", PREFIX + "-redis"],
        "network": PREFIX, "volumes": [PREFIX + "-data", PREFIX + "-db", PREFIX + "-redis"],
    }
    private_file(CONFIG, json.dumps(config))
    db_env = PRIVATE / "seafile-db.env"
    app_env = PRIVATE / "seafile-app.env"
    redis_env = PRIVATE / "seafile-redis.env"
    private_file(db_env, "MYSQL_ROOT_PASSWORD=" + config["mysqlRootPassword"] + "\nMYSQL_ROOT_HOST=%\n")
    private_file(redis_env, "SEAFILE_TEST_REDIS_PASSWORD=" + config["redisPassword"] + "\n")
    settings = {
        "SEAFILE_MYSQL_DB_HOST": PREFIX + "-db", "SEAFILE_MYSQL_DB_PORT": "3306",
        "SEAFILE_MYSQL_DB_USER": "seafile", "SEAFILE_MYSQL_DB_PASSWORD": config["mysqlPassword"],
        "SEAFILE_MYSQL_DB_CCNET_DB_NAME": "ccnet_db", "SEAFILE_MYSQL_DB_SEAFILE_DB_NAME": "seafile_db",
        "SEAFILE_MYSQL_DB_SEAHUB_DB_NAME": "seahub_db",
        "INIT_SEAFILE_MYSQL_ROOT_PASSWORD": config["mysqlRootPassword"],
        "INIT_SEAFILE_ADMIN_EMAIL": config["username"], "INIT_SEAFILE_ADMIN_PASSWORD": config["password"],
        "SEAFILE_SERVER_HOSTNAME": "127.0.0.1:" + str(port), "SEAFILE_SERVER_PROTOCOL": "http",
        "SEAFILE_SERVER_LETSENCRYPT": "false", "TIME_ZONE": "Etc/UTC", "CACHE_PROVIDER": "redis",
        "REDIS_HOST": PREFIX + "-redis", "REDIS_PORT": "6379", "REDIS_PASSWORD": config["redisPassword"],
        "JWT_PRIVATE_KEY": config["jwtKey"],
    }
    private_file(app_env, "".join(key + "=" + value + "\n" for key, value in settings.items()))
    podman("network", "create", *LABEL, PREFIX)
    for volume in config["volumes"]:
        podman("volume", "create", *LABEL, volume)
    podman("run", "--detach", "--pull=never", "--name", PREFIX + "-db", *LABEL, "--network", PREFIX,
        "--env-file", str(db_env), "--volume", PREFIX + "-db:/var/lib/mysql", IMAGES[1])
    podman("run", "--detach", "--pull=never", "--name", PREFIX + "-redis", *LABEL, "--network", PREFIX,
        "--env-file", str(redis_env), "--volume", PREFIX + "-redis:/data", IMAGES[2],
        "sh", "-c", 'exec redis-server --requirepass "$SEAFILE_TEST_REDIS_PASSWORD"')
    podman("run", "--detach", "--pull=never", "--name", PREFIX, *LABEL, "--network", PREFIX,
        "--publish", "127.0.0.1:" + str(port) + ":80/tcp", "--env-file", str(app_env),
        "--volume", PREFIX + "-data:/shared", IMAGES[0])
    print("Seafile fixture containers started; waiting for the dedicated instance", flush=True)
    ready(config)

def request(config, method, path, form=None, token=None):
    data = None if form is None else urllib.parse.urlencode(form).encode()
    headers = {} if token is None else {"Authorization": "Bearer " + token}
    with urllib.request.urlopen(urllib.request.Request(config["url"] + path, data=data,
            headers=headers, method=method), timeout=10) as response:
        raw = response.read()
        return json.loads(raw) if raw else None

def ready(config):
    token = None
    for attempt in range(90):
        try:
            value = request(config, "POST", "/api2/auth-token/",
                {"username": config["username"], "password": config["password"]})
            token = value["token"]
            break
        except (OSError, KeyError, json.JSONDecodeError):
            time.sleep(2)
    if token is None:
        raise RuntimeError("Dedicated Seafile did not become ready; inspect only this task's private container logs")
    if "recipient" not in config:
        account = request(config, "PUT", "/api2/accounts/" + urllib.parse.quote(config["recipientLogin"], safe="") + "/",
            {"password": config["recipientPassword"], "is_staff": "false", "is_active": "true"}, token)
        # Seafile 13 separates contact/login email from the native username used by sharing.
        native_recipient = account.get("email")
        if not isinstance(native_recipient, str) or not native_recipient or any(ord(char) < 32 for char in native_recipient):
            raise RuntimeError("Seafile did not confirm the receiver native identity")
        config["recipient"] = native_recipient
    config["token"] = token
    temporary = CONFIG.with_suffix(".tmp")
    with temporary.open("w") as output:
        json.dump(config, output)
    os.chmod(temporary, 0o600)
    temporary.replace(CONFIG)
    print("SEAFILE_READY " + config["url"] + " CONFIG=" + str(CONFIG), flush=True)

if __name__ == "__main__":
    try:
        if len(sys.argv) == 2 and sys.argv[1] == "ready":
            ready(json.loads(CONFIG.read_text()))
        elif len(sys.argv) == 1:
            start()
        else:
            raise RuntimeError("Usage: seafile-fixture.py [ready]")
    except subprocess.CalledProcessError as error:
        print("Fixture command failed: podman " + error.cmd[1] + "; exit " + str(error.returncode), file=sys.stderr)
        sys.exit(1)
    except Exception as error:
        print("Seafile fixture failed: " + type(error).__name__, file=sys.stderr)
        sys.exit(1)
