#!/usr/bin/env python3
"""仅用于 Podman 协议契约验证的 Nextcloud/Seafile 受控服务。"""
import base64
import hmac
import json
import threading
from itertools import count
from email.utils import formatdate
import uuid
from email.parser import BytesParser
from email.policy import default
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, quote, unquote, urlparse
from xml.sax.saxutils import escape

LIMIT = 2 * 1024 * 1024
LIBRARY = "00000000-0000-0000-0000-000000000001"
LOCK = threading.RLock()
FILES = {"nextcloud": {"/": None}, "seafile": {"/": None}}
FLOWS = {}
PASSWORDS = set()
TRANSFERS = {}
NEXTCLOUD_IDS = {"/": "1"}
NEXTCLOUD_NEXT_ID = count(2)
NEXTCLOUD_MODIFIED = {}

def nextcloud_id(node):
    if node not in NEXTCLOUD_IDS:
        NEXTCLOUD_IDS[node] = str(next(NEXTCLOUD_NEXT_ID))
    return NEXTCLOUD_IDS[node]


def path(value):
    if not value.startswith("/") or any(p in (".", "..") or "\x00" in p for p in value.split("/")):
        raise ValueError("invalid path")
    return value.rstrip("/") or "/"

class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def reply(self, status=200, value=None, content_type="application/json"):
        body = value if isinstance(value, bytes) else json.dumps(value).encode()
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def body(self):
        length = int(self.headers.get("Content-Length", "0"))
        if not 0 <= length <= LIMIT:
            raise ValueError("body exceeds fixture limit")
        data = self.rfile.read(length)
        if len(data) != length:
            raise ValueError("short body")
        return data

    def run_request(self):
        try:
            with LOCK:
                self.dispatch()
        except (ValueError, KeyError, TypeError, UnicodeError):
            self.reply(400, {"error": "invalid fixture request"})
        except BrokenPipeError:
            pass

    do_GET = do_POST = do_PUT = do_DELETE = do_PROPFIND = do_MKCOL = do_MOVE = run_request

    def dispatch(self):
        parsed = urlparse(self.path)
        route = unquote(parsed.path)
        query = parse_qs(parsed.query, keep_blank_values=True)
        def parameter(name, fallback="/"):
            return query.get(name, [fallback])[0]
        if route == "/health":
            return self.reply(value={"ready": True})
        if route == "/nextcloud/index.php/login/v2" and self.command == "POST":
            flow = uuid.uuid4().hex
            FLOWS[flow] = False
            base = "http://" + self.headers["Host"] + "/nextcloud/login/v2/"
            return self.reply(value={"login": base + "flow/" + flow, "poll": {"endpoint": base + "poll", "token": flow}})
        if route.startswith("/nextcloud/login/v2/flow/"):
            flow = route.rsplit("/", 1)[1]
            if flow not in FLOWS:
                return self.reply(404, {})
            FLOWS[flow] = True
            return self.reply(value=b"<p>Fixture authorization approved.</p>", content_type="text/html")
        if route == "/nextcloud/login/v2/poll" and self.command == "POST":
            flow = parse_qs(self.body().decode()).get("token", [""])[0]
            if not FLOWS.get(flow):
                return self.reply(404, {})
            del FLOWS[flow]
            password = "fixture-" + uuid.uuid4().hex
            PASSWORDS.add(password)
            return self.reply(value={"server": "http://" + self.headers["Host"] + "/nextcloud", "loginName": "fixture-user", "appPassword": password})
        if route.startswith("/nextcloud/"):
            expected = set("Basic " + base64.b64encode(("fixture-user:" + password).encode()).decode() for password in PASSWORDS)
            authorization = self.headers.get("Authorization", "")
            if not any(hmac.compare_digest(authorization, value) for value in expected):
                return self.reply(401, {})
            if route == "/nextcloud/ocs/v2.php/cloud/user":
                return self.reply(value={"ocs": {"meta": {"statuscode": 100}, "data": {"id": "fixture-uid", "display-name": "Fixture"}}})
            if route == "/nextcloud/ocs/v2.php/core/apppassword" and self.command == "DELETE":
                decoded = base64.b64decode(authorization[6:]).decode()
                PASSWORDS.discard(decoded.split(":", 1)[1])
                return self.reply(value={"ocs": {"meta": {"statuscode": 100}, "data": {}}})
            prefix = "/nextcloud/remote.php/dav/files/fixture-uid"
            if not route.startswith(prefix + "/"):
                return self.reply(404, {})
            target = path(route[len(prefix):])
            return self.dav(target, prefix)
        if route.startswith("/seafile/seafhttp/"):
            return self.transfer(route)
        if route.startswith("/seafile/"):
            authorization = self.headers.get("Authorization", "")
            if authorization not in ("Bearer fixture-account-token", "Bearer fixture-repo-token", "Bearer fixture-readonly-repo-token"):
                return self.reply(401, {})
            repo_token = authorization != "Bearer fixture-account-token"
            readonly = authorization == "Bearer fixture-readonly-repo-token"
            if route == "/seafile/api2/account/info/" and not repo_token:
                return self.reply(value={"email": "fixture@example.test"})
            if route == "/seafile/api2/repos/" and not repo_token:
                return self.reply(value=[{"id": LIBRARY, "name": "Fixture", "permission": "rw"}])
            if route == "/seafile/api/v2.1/via-repo-token/repo-info/" and repo_token:
                return self.reply(value={"repo_id": LIBRARY, "repo_name": "Fixture"})
            scope = "/seafile/api/v2.1/via-repo-token/" if repo_token else "/seafile/api2/repos/" + LIBRARY + "/"
            file_scope = scope if repo_token else "/seafile/api/v2.1/repos/" + LIBRARY + "/"
            if not (route.startswith(scope) or route.startswith(file_scope)):
                return self.reply(404, {})
            operation = route.rstrip("/").rsplit("/", 1)[1]
            target = path(parameter("path" if repo_token else "p"))
            return self.seafile(operation, target, repo_token, readonly)
        return self.reply(404, {})

    def dav(self, target, prefix):
        files = FILES["nextcloud"]
        if self.command == "PROPFIND":
            self.body()
            if target not in files:
                return self.reply(404, {})
            nodes = [target]
            if files[target] is None and self.headers.get("Depth") != "0":
                nodes += [p for p in files if p != "/" and p.rsplit("/", 1)[0] == target.rstrip("/")]
            responses = []
            for node in nodes:
                value = files[node]
                href = prefix + quote(node, safe="/") + ("/" if value is None and node != "/" else "")
                responses.append("<d:response><d:href>" + escape(href) + "</d:href><d:propstat><d:prop>" +
                    "<d:displayname>" + escape(node.rsplit("/", 1)[-1]) + "</d:displayname><d:resourcetype>" +
                    ("<d:collection/>" if value is None else "") + "</d:resourcetype><d:getcontentlength>" +
                    str(len(value) if value is not None else 0) + "</d:getcontentlength>" +
                    "<oc:fileid>" + nextcloud_id(node) + "</oc:fileid><oc:permissions>RDNVW</oc:permissions>" +
                    "<d:getlastmodified>" + NEXTCLOUD_MODIFIED.setdefault(node, formatdate(usegmt=True)) +
                    "</d:getlastmodified></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>")
            return self.reply(207, ('<d:multistatus xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns">' + "".join(responses) + "</d:multistatus>").encode(), "application/xml")
        if self.command == "GET":
            value = files.get(target)
            return self.reply(404, {}) if value is None else self.reply(value=value, content_type="application/octet-stream")
        if self.command in ("PUT", "MKCOL"):
            parent = target.rsplit("/", 1)[0] or "/"
            if parent not in files or files[parent] is not None:
                return self.reply(409, {})
            files[target] = self.body() if self.command == "PUT" else None
            nextcloud_id(target)
            NEXTCLOUD_MODIFIED[target] = formatdate(usegmt=True)
            return self.reply(201, b"")
        if self.command == "MOVE":
            destination = path(unquote(urlparse(self.headers["Destination"]).path)[len(prefix):])
            if target not in files:
                return self.reply(404, {})
            if destination in files:
                return self.reply(412, {})
            for node in list(files):
                if node == target or node.startswith(target + "/"):
                    new_path = destination + node[len(target):]
                    files[new_path] = files.pop(node)
                    NEXTCLOUD_IDS[new_path] = NEXTCLOUD_IDS.pop(node, nextcloud_id(new_path))
                    if node in NEXTCLOUD_MODIFIED:
                        NEXTCLOUD_MODIFIED[new_path] = NEXTCLOUD_MODIFIED.pop(node)
            return self.reply(201, b"")
        if self.command == "DELETE":
            for node in list(files):
                if node == target or node.startswith(target + "/"):
                    del files[node]
                    NEXTCLOUD_IDS.pop(node, None)
                    NEXTCLOUD_MODIFIED.pop(node, None)
            return self.reply(204, b"")
        return self.reply(405, {})

    def seafile(self, operation, target, repo_token, readonly):
        files = FILES["seafile"]
        if self.command == "GET":
            if operation == "dir":
                if target not in files or files[target] is not None:
                    return self.reply(404, {})
                items = [{"name": p.rsplit("/", 1)[-1], "id": "content-hash", "type": "dir" if value is None else "file",
                    "size": len(value) if value is not None else 0, "mtime": 1, "permission": "r" if readonly else "rw"}
                    for p, value in files.items() if p != "/" and p.rsplit("/", 1)[0] == target.rstrip("/")]
                return self.reply(value={"dirent_list": items, "user_perm": "r" if readonly else "rw"} if repo_token else items)
            if operation in ("file", "download-link", "upload-link"):
                token = uuid.uuid4().hex
                TRANSFERS[token] = ("upload" if operation == "upload-link" else "download", target, readonly)
                return self.reply(value="http://" + self.headers["Host"] + "/seafile/seafhttp/" + token)
        if readonly:
            return self.reply(403, {})
        if self.command == "DELETE":
            for node in list(files):
                if node == target or node.startswith(target + "/"):
                    del files[node]
            return self.reply(value="success")
        if self.command == "POST":
            form = parse_qs(self.body().decode())
            action = form.get("operation", [""])[0]
            if action == "mkdir":
                files[target] = None
                return self.reply(201, "success")
            if action == "rename":
                destination = path((target.rsplit("/", 1)[0] or "") + "/" + form["newname"][0])
                if target not in files or destination in files:
                    return self.reply(409, {})
                for node in list(files):
                    if node == target or node.startswith(target + "/"):
                        files[destination + node[len(target):]] = files.pop(node)
                return self.reply(value="success")
        return self.reply(405, {})

    def transfer(self, route):
        token = route.rsplit("/", 1)[1]
        if token not in TRANSFERS:
            return self.reply(404, {})
        operation, target, readonly = TRANSFERS[token]
        if operation == "download":
            value = FILES["seafile"].get(target)
            return self.reply(404, {}) if value is None else self.reply(value=value, content_type="application/octet-stream")
        if readonly:
            return self.reply(403, {})
        message = BytesParser(policy=default).parsebytes(("Content-Type: " + self.headers["Content-Type"] + "\r\nMIME-Version: 1.0\r\n\r\n").encode() + self.body())
        fields = {}
        for part in message.iter_parts():
            name = part.get_param("name", header="content-disposition")
            fields[name] = (part.get_filename(), part.get_payload(decode=True))
        parent = fields["parent_dir"][1].decode()
        if path(parent) != target:
            return self.reply(403, {})
        name, content = fields["file"]
        if "/" in name or "\\" in name:
            raise ValueError("invalid filename")
        FILES["seafile"][path(parent.rstrip("/") + "/" + name)] = content
        return self.reply(value=[{"name": name, "id": "content-hash", "size": len(content)}])

if __name__ == "__main__":
    print("storage cloud fixture listening on 8081", flush=True)
    ThreadingHTTPServer(("0.0.0.0", 8081), Handler).serve_forever()
