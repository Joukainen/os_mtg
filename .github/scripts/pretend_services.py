"""Plays agentmail.to and the Google script of the owner for server-setup.yml, so that nothing is sent anywhere. Usage: pretend_services.py <folder>"""
import base64
import hashlib
import http.server
import json
import pathlib
import sys
import urllib.parse

folder = pathlib.Path(sys.argv[1])
(folder / "drive").mkdir(parents=True, exist_ok=True)


class Handler(http.server.BaseHTTPRequestHandler):
    def answer(self, status, text, **headers):
        self.send_response(status)
        for name, value in headers.items():
            self.send_header(name, value)
        self.send_header("Content-Length", str(len(text)))
        self.end_headers()
        self.wfile.write(text.encode())

    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        address = urllib.parse.urlsplit(self.path)
        if address.path.endswith("/messages/send"):
            if self.headers["Authorization"] != "Bearer pretend-key-0123456789":
                return self.answer(403, '{"code":"forbidden"}')
            with open(folder / "mail.txt", "a") as mail:
                mail.write(json.loads(body)["to"] + " " + " ".join(json.loads(body)["text"].split()) + "\n")
            return self.answer(200, '{"message_id":"one","thread_id":"one"}')
        # Google answers with the address of the answer.
        data = base64.b64decode(body)
        name = urllib.parse.parse_qs(address.query)["name"][0]
        (folder / "drive" / name).write_bytes(data)
        self.answer(302, "", Location="/answer?" + hashlib.sha256(data).hexdigest())

    def do_GET(self):
        self.answer(200, "OK " + urllib.parse.urlsplit(self.path).query)


http.server.ThreadingHTTPServer(("127.0.0.1", 9100), Handler).serve_forever()
