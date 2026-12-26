"""Поддельный Telegram Bot API для проверки приложения на эмуляторе.

Запуск:  python fake_telegram.py <папка для принятых фото>
Сборка:  gradlew assembleDebug -PtelegramUrl=http://10.0.2.2:8099

Управление (открывать обычными GET-запросами):
  /_mode/<режим>   ok, 500, html, flood, badtoken, kicked, norights, moved, reject, drop, slow
  /_added          бота «добавили» в группу: она появится в getUpdates
  /_log            что принято, в виде JSON
"""
import json
import socket
import sys
import threading
import time
from email.parser import BytesParser
from email.policy import HTTP
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs

TOKEN = "123456789:test_token_test_token_test_token_123"
GROUP = {"id": -4001, "type": "group", "title": "Рабочие фото"}
MOVED_ID = -1004001

out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
lock = threading.Lock()
state = {"mode": "ok", "added": False, "message": 0}
log = []

ERRORS = {
    "500": (500, "Internal Server Error", None),
    "flood": (429, "Too Many Requests: retry after 5", {"retry_after": 5}),
    "badtoken": (401, "Unauthorized", None),
    "kicked": (403, "Forbidden: bot was kicked from the group chat", None),
    "norights": (400, "Bad Request: not enough rights to send photos to the chat", None),
    "reject": (400, "Bad Request: IMAGE_PROCESS_FAILED", None),
}


def jpeg_size(data):
    """Размер картинки и наличие EXIF по заголовкам JPEG."""
    position, exif = 2, False
    while position < len(data):
        marker, length = data[position + 1], int.from_bytes(data[position + 2:position + 4], "big")
        if marker == 0xE1 and data[position + 4:position + 8] == b"Exif":
            exif = True
        if marker in (0xC0, 0xC1, 0xC2):
            height, width = (int.from_bytes(data[position + at:position + at + 2], "big") for at in (5, 7))
            return f"{width}x{height}", exif
        position += 2 + length
    return "?", exif


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def reply(self, code, body, kind="application/json"):
        data = body.encode() if isinstance(body, str) else json.dumps(body, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def ok(self, result):
        self.reply(200, {"ok": True, "result": result})

    def error(self, code, description, parameters=None):
        body = {"ok": False, "error_code": code, "description": description}
        self.reply(code, body | ({"parameters": parameters} if parameters else {}))

    def do_GET(self):
        command, _, value = self.path.strip("/").partition("/")
        if command == "_mode":
            state["mode"] = value
        elif command == "_added":
            state["added"] = True
        elif command != "_log":
            return self.error(404, "Not Found")
        self.reply(200, log if command == "_log" else state)

    def read_body(self):
        left, chunks = int(self.headers["Content-Length"]), []
        while left:
            slow = state["mode"] == "slow"
            chunk = self.rfile.read(min(left, 16384 if slow else 65536))
            if not chunk:
                break
            chunks.append(chunk)
            left -= len(chunk)
            if slow:
                time.sleep(0.5)
        return b"".join(chunks)

    def do_POST(self):
        body = self.read_body()
        _, bot, method = self.path.split("/")
        mode = state["mode"]
        if bot != f"bot{TOKEN}" or mode == "badtoken":
            return self.error(401, "Unauthorized")
        if mode == "drop":
            self.close_connection = True
            return self.connection.close()
        if mode == "html":
            return self.reply(200, "<html>Войдите в сеть Wi-Fi</html>", "text/html")

        if method == "getMe":
            return self.ok({"id": 123456789, "is_bot": True, "first_name": "Камера", "username": "my_work_bot"})
        if method == "getUpdates":
            member = {"chat": GROUP, "new_chat_member": {"status": "member"}}
            return self.ok([{"update_id": 1, "my_chat_member": member}] if state["added"] else [])

        fields, files = self.parse(body)
        if mode == "moved" and int(fields["chat_id"]) == GROUP["id"]:
            description = "Bad Request: group chat was upgraded to a supergroup chat"
            return self.error(400, description, {"migrate_to_chat_id": MOVED_ID})
        if mode in ERRORS:
            code, description, parameters = ERRORS[mode]
            if mode == "flood":
                state["mode"] = "ok"
            return self.error(code, description, parameters)
        if int(fields["chat_id"]) not in (GROUP["id"], MOVED_ID):
            return self.error(400, "Bad Request: chat not found")

        with lock:
            state["message"] += 1
            number = state["message"]
        photos = []
        for name, data in files.items():
            (out / f"{number:03}-{name}.jpg").write_bytes(data)
            size, exif = jpeg_size(data)
            photos.append({"name": name, "bytes": len(data), "size": size, "exif": exif})
        media = json.loads(fields.get("media", "[]"))
        log.append({
            "time": time.strftime("%H:%M:%S"),
            "method": method,
            "chat": int(fields["chat_id"]),
            "text": fields.get("text") or fields.get("caption") or [m.get("caption") for m in media],
            "photos": photos,
        })
        print(json.dumps(log[-1], ensure_ascii=False), flush=True)
        message = {"message_id": number, "chat": GROUP, "date": int(time.time())}
        self.ok([message] * len(media) if method == "sendMediaGroup" else message)

    def parse(self, body):
        kind = self.headers["Content-Type"]
        if kind.startswith("application/x-www-form-urlencoded"):
            return {key: values[0] for key, values in parse_qs(body.decode()).items()}, {}
        message = BytesParser(policy=HTTP).parsebytes(f"Content-Type: {kind}\r\n\r\n".encode() + body)
        fields, files = {}, {}
        for part in message.iter_parts():
            name = part.get_param("name", header="content-disposition")
            data = part.get_payload(decode=True)
            if part.get_filename():
                files[name] = data
            else:
                fields[name] = data.decode()
        return fields, files


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    print("готов: http://127.0.0.1:8099", flush=True)
    server = ThreadingHTTPServer(("127.0.0.1", 8099), Handler)
    # Маленький буфер, чтобы в режиме slow приложение видело настоящий ход отправки.
    server.socket.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 8192)
    server.serve_forever()
