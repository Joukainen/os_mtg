import http.server,os,re,sys
os.chdir(sys.argv[1])
class H(http.server.SimpleHTTPRequestHandler):
    def end_headers(self): self.send_header("Cache-Control","no-store"); super().end_headers()
    def do_POST(self):
        n=re.fullmatch(r"/save/([a-z0-9-]+\.(png|webp))",self.path)
        if not n: self.send_error(404); return
        open("out/"+n[1],"wb").write(self.rfile.read(int(self.headers["Content-Length"]))); self.send_response(204); self.end_headers()
    def log_message(self,*a): pass
http.server.ThreadingHTTPServer(("127.0.0.1",8099),H).serve_forever()
