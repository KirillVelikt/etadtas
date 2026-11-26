import os, json, socket, threading, secrets, sqlite3
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse
import tkinter as tk
from tkinter import ttk, messagebox
import requests

ROOT = os.path.dirname(os.path.abspath(__file__))
ENV_FILE = os.path.join(ROOT, ".env")
DB_FILE = os.path.join(ROOT, "orders.sqlite3")

def read_env():
    result = {}
    if os.path.isfile(ENV_FILE):
        with open(ENV_FILE, encoding="utf-8") as f:
            for line in f:
                line=line.strip()
                if line and not line.startswith("#") and "=" in line:
                    k,v=line.split("=",1); result[k.strip()]=v.strip()
    return result

CFG=read_env()
SHOP=CFG.get("YOOKASSA_SHOP_ID","")
SECRET=CFG.get("YOOKASSA_SECRET_KEY","")
TOKEN=CFG.get("APP_TOKEN","")
HOST=CFG.get("HOST","0.0.0.0")
PORT=int(CFG.get("PORT","8765"))
RETURN_URL=CFG.get("RETURN_URL","https://example.com/payment-return")
API="https://api.yookassa.ru/v3"

def init_db():
    with sqlite3.connect(DB_FILE) as db:
        db.execute("""CREATE TABLE IF NOT EXISTS orders(
            order_id TEXT PRIMARY KEY, payment_id TEXT UNIQUE, amount TEXT,
            status TEXT, paid INTEGER, created_at TEXT)""")
init_db()

def call_yookassa(method,path,payload=None,idempotence_key=None):
    if not SHOP or not SECRET or "YOUR_" in SHOP or "YOUR_" in SECRET:
        raise RuntimeError("Сначала заполните Shop ID и Secret Key в локальном pc/.env")
    headers={"Content-Type":"application/json"}
    if idempotence_key: headers["Idempotence-Key"]=idempotence_key
    response=requests.request(method,API+path,auth=(SHOP,SECRET),headers=headers,json=payload,timeout=25)
    if response.status_code >= 400:
        raise RuntimeError(f"YooKassa API вернула {response.status_code}: {response.text[:350]}")
    return response.json()

def create_payment(amount,description):
    amount=int(amount)
    if not 1 <= amount <= 1_000_000: raise ValueError("Сумма должна быть 1–1 000 000 RUB")
    order_id=secrets.token_hex(10)
    payload={
        "amount":{"value":f"{amount:.2f}","currency":"RUB"},
        "capture":True,
        "confirmation":{"type":"redirect","return_url":RETURN_URL},
        "description":str(description)[:128] or f"Заказ {order_id}",
        "metadata":{"order_id":order_id}
    }
    p=call_yookassa("POST","/payments",payload,secrets.token_hex(16))
    checkout=(p.get("confirmation") or {}).get("confirmation_url","")
    if not checkout.startswith("https://"): raise RuntimeError("Провайдер не вернул HTTPS-ссылку оплаты")
    with sqlite3.connect(DB_FILE) as db:
        db.execute("INSERT INTO orders VALUES(?,?,?,?,?,?)",
                   (order_id,p["id"],f"{amount:.2f}",p.get("status","pending"),int(p.get("paid",False)),p.get("created_at","")))
    return {"order_id":order_id,"payment_id":p["id"],"amount":f"{amount:.2f}",
            "status":p.get("status","pending"),"paid":bool(p.get("paid")),"confirmation_url":checkout}

def read_payment_status(payment_id):
    p=call_yookassa("GET","/payments/"+payment_id)
    paid=p.get("status")=="succeeded" and bool(p.get("paid"))
    with sqlite3.connect(DB_FILE) as db:
        db.execute("UPDATE orders SET status=?,paid=? WHERE payment_id=?",
                   (p.get("status","unknown"),int(paid),payment_id))
    return {"payment_id":payment_id,"status":p.get("status","unknown"),"paid":paid,
            "amount":(p.get("amount") or {}).get("value","")}

class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args): pass
    def send_json(self,code,obj):
        data=json.dumps(obj,ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type","application/json; charset=utf-8")
        self.send_header("Cache-Control","no-store")
        self.end_headers()
        self.wfile.write(data)
    def authorized(self):
        supplied=self.headers.get("Authorization","")
        return bool(TOKEN) and secrets.compare_digest(supplied,"Bearer "+TOKEN)
    def do_GET(self):
        if not self.authorized(): return self.send_json(401,{"error":"unauthorized"})
        path=urlparse(self.path).path
        if path.startswith("/payment/"):
            pid=path[len("/payment/"):]
            if not pid or len(pid)>100 or "/" in pid: return self.send_json(400,{"error":"invalid payment id"})
            try: return self.send_json(200,read_payment_status(pid))
            except Exception as e: return self.send_json(502,{"error":str(e)})
        self.send_json(404,{"error":"not found"})
    def do_POST(self):
        if not self.authorized(): return self.send_json(401,{"error":"unauthorized"})
        if urlparse(self.path).path!="/payment": return self.send_json(404,{"error":"not found"})
        try:
            n=int(self.headers.get("Content-Length","0"))
            if n<=0 or n>4096: return self.send_json(413,{"error":"invalid request size"})
            body=json.loads(self.rfile.read(n).decode("utf-8"))
            return self.send_json(201,create_payment(body.get("amount"),body.get("description","Terminal order")))
        except Exception as e: return self.send_json(400,{"error":str(e)})

def local_ip():
    s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM)
    try: s.connect(("1.1.1.1",53)); return s.getsockname()[0]
    except OSError: return "127.0.0.1"
    finally: s.close()

class DesktopApp:
    def __init__(self,root):
        root.title("YooKassa Terminal — PC control")
        root.geometry("590x360")
        ttk.Label(root,text="УПРАВЛЕНИЕ ТЕРМИНАЛОМ",font=("Arial",15,"bold")).pack(pady=14)
        ttk.Label(root,text="Боевой режим: успешная оплата списывает реальные деньги.",foreground="#a00000").pack()
        ttk.Label(root,text=f"Адрес для телефона: http://{local_ip()}:{PORT}").pack(pady=12)
        ttk.Label(root,text="Секретный ключ читается только из локального pc/.env").pack()
        ttk.Label(root,text="Не публикуйте .env и не открывайте порт сервера в интернет.",wraplength=550).pack(pady=6)
        missing=[name for name,val in [("Shop ID",SHOP),("Secret Key",SECRET),("APP_TOKEN",TOKEN)] if not val or "YOUR_" in val or "replace_" in val]
        msg="Не заполнено: "+", ".join(missing) if missing else "Настройки найдены. Локальный API запущен."
        ttk.Label(root,text=msg,wraplength=550).pack(pady=10)
        ttk.Button(root,text="Проверить настройки",command=lambda:messagebox.showinfo("Настройки",msg)).pack()

if __name__=="__main__":
    threading.Thread(target=lambda:ThreadingHTTPServer((HOST,PORT),Handler).serve_forever(),daemon=True).start()
    root=tk.Tk(); DesktopApp(root); root.mainloop()
