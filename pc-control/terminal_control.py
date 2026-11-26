#!/usr/bin/env python3
"""TerminalYumani PC remote — local-network demo controller only.

This application does not connect to YooKassa, create charges, or verify payments.
All green/red results sent to the Android terminal are explicitly demo results.
"""

from __future__ import annotations

import hashlib
import hmac
import json
import queue
import socket
import threading
import uuid
from datetime import datetime
from decimal import Decimal, InvalidOperation
from pathlib import Path
import tkinter as tk
from tkinter import messagebox, ttk

BASE_DIR = Path(__file__).resolve().parent
CONFIG_PATH = BASE_DIR / "config.json"
DEFAULT_CONFIG = {
    "pairing_token": "CHANGE_ME_IN_BOTH_DEVICES",
    "listen_port": 45555,
    "command_port": 45557,
    "demo_mode": True,
}


def load_config() -> dict:
    """Load settings and validate their shape; create a safe sample if absent."""
    if not CONFIG_PATH.exists():
        save_config(DEFAULT_CONFIG.copy())
        return DEFAULT_CONFIG.copy()

    try:
        data = json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise RuntimeError(f"Не удалось прочитать config.json: {exc}") from exc

    if not isinstance(data, dict):
        raise RuntimeError("config.json должен содержать JSON-объект")

    config = DEFAULT_CONFIG.copy()
    config.update(data)
    token = config.get("pairing_token")
    if not isinstance(token, str) or len(token.strip()) < 8:
        raise RuntimeError("pairing_token должен содержать минимум 8 символов")
    for key in ("listen_port", "command_port"):
        try:
            port = int(config[key])
        except (TypeError, ValueError) as exc:
            raise RuntimeError(f"{key} должен быть целым числом") from exc
        if not 1 <= port <= 65535:
            raise RuntimeError(f"{key} должен быть в диапазоне 1–65535")
        config[key] = port
    if config["listen_port"] == config["command_port"]:
        raise RuntimeError("Порты маячков и команд должны различаться")
    config["pairing_token"] = token.strip()
    config["demo_mode"] = True
    return config


def save_config(config: dict) -> None:
    CONFIG_PATH.write_text(
        json.dumps(config, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )


def make_signature(token: str, canonical: str) -> str:
    return hmac.new(
        token.encode("utf-8"), canonical.encode("utf-8"), hashlib.sha256
    ).hexdigest()


class TerminalControlApp:
    def __init__(self, root: tk.Tk) -> None:
        self.root = root
        self.root.title("Терминал Юмани — ПК-пульт · ДЕМО")
        self.root.geometry("950x650")
        self.root.minsize(820, 560)

        self.config = load_config()
        self.devices: dict[str, dict] = {}
        self.device_rows: list[str] = []
        self.events: queue.Queue[tuple[str, object]] = queue.Queue()
        self.current_order_id: str | None = None
        self.listener: socket.socket | None = None
        self.running = True

        self._build_ui()
        self._start_listener()
        self.root.after(150, self._drain_events)
        self.root.protocol("WM_DELETE_WINDOW", self.close)
        self.log("Пульт запущен. Все результаты работают только в ДЕМО-режиме.")

    def _build_ui(self) -> None:
        outer = ttk.Frame(self.root, padding=12)
        outer.pack(fill="both", expand=True)

        banner = ttk.Label(
            outer,
            text="ТЕРМИНАЛ ЮМАНИ · ДЕМОНСТРАЦИОННЫЙ ПУЛЬТ · БЕЗ СПИСАНИЙ",
            anchor="center",
            font=("Segoe UI", 11, "bold"),
        )
        banner.pack(fill="x", pady=(0, 10))

        body = ttk.Frame(outer)
        body.pack(fill="both", expand=True)

        left = ttk.LabelFrame(body, text="Найденные терминалы", padding=8)
        left.pack(side="left", fill="y", padx=(0, 8))

        self.terminal_list = tk.Listbox(left, width=34, height=20, exportselection=False)
        self.terminal_list.pack(fill="both", expand=True)
        ttk.Button(left, text="Обновить список", command=self.refresh_list).pack(
            fill="x", pady=(8, 0)
        )

        right = ttk.Frame(body)
        right.pack(side="left", fill="both", expand=True)

        connection = ttk.LabelFrame(right, text="Подключение", padding=8)
        connection.pack(fill="x")
        ttk.Label(connection, text="Общий код подключения (должен совпадать с кодом в Android):").pack(
            anchor="w"
        )
        token_row = ttk.Frame(connection)
        token_row.pack(fill="x", pady=(4, 0))
        self.token_var = tk.StringVar(value=self.config["pairing_token"])
        self.token_entry = ttk.Entry(token_row, textvariable=self.token_var, show="•")
        self.token_entry.pack(side="left", fill="x", expand=True)
        ttk.Button(token_row, text="Показать", command=self._toggle_token).pack(
            side="left", padx=(5, 0)
        )
        ttk.Button(token_row, text="Сохранить код", command=self.save_pairing_token).pack(
            side="left", padx=(5, 0)
        )

        order = ttk.LabelFrame(right, text="Новый демонстрационный заказ", padding=8)
        order.pack(fill="x", pady=(8, 0))
        self.item_var = tk.StringVar(value="Тестовый товар")
        self.quantity_var = tk.StringVar(value="1")
        self.price_var = tk.StringVar(value="100.00")

        ttk.Label(order, text="Название товара").grid(row=0, column=0, sticky="w")
        ttk.Entry(order, textvariable=self.item_var).grid(
            row=1, column=0, sticky="ew", padx=(0, 8)
        )
        ttk.Label(order, text="Количество").grid(row=0, column=1, sticky="w")
        ttk.Entry(order, textvariable=self.quantity_var, width=10).grid(
            row=1, column=1, sticky="ew", padx=(0, 8)
        )
        ttk.Label(order, text="Цена за единицу, ₽").grid(row=0, column=2, sticky="w")
        ttk.Entry(order, textvariable=self.price_var, width=15).grid(
            row=1, column=2, sticky="ew"
        )
        order.columnconfigure(0, weight=1)

        self.total_var = tk.StringVar(value="Итого: 100.00 ₽")
        ttk.Label(order, textvariable=self.total_var, font=("Segoe UI", 10, "bold")).grid(
            row=2, column=0, columnspan=3, sticky="w", pady=(8, 0)
        )
        ttk.Button(order, text="Создать заказ и отправить на телефон", command=self.create_order).grid(
            row=3, column=0, columnspan=3, sticky="ew", pady=(8, 0)
        )

        actions = ttk.LabelFrame(right, text="Результат демонстрации", padding=8)
        actions.pack(fill="x", pady=(8, 0))
        ttk.Button(
            actions,
            text="Показать зелёный результат (ДЕМО)",
            command=lambda: self.send_demo_result("paid"),
        ).pack(fill="x", pady=3)
        ttk.Button(
            actions,
            text="Показать красный результат (ДЕМО)",
            command=lambda: self.send_demo_result("rejected"),
        ).pack(fill="x", pady=3)
        self.current_order_var = tk.StringVar(value="Активный заказ: нет")
        ttk.Label(actions, textvariable=self.current_order_var).pack(anchor="w", pady=(5, 0))

        log_frame = ttk.LabelFrame(right, text="Журнал событий", padding=8)
        log_frame.pack(fill="both", expand=True, pady=(8, 0))
        self.log_text = tk.Text(log_frame, height=12, wrap="word", state="disabled")
        self.log_text.pack(fill="both", expand=True)

        footer = ttk.Label(
            outer,
            text="UDP: маячки 45555 · команды 45557 · Совпадающий код защищает демо-команды HMAC-SHA256",
            anchor="center",
        )
        footer.pack(fill="x", pady=(8, 0))

    def _toggle_token(self) -> None:
        self.token_entry.configure(show="" if self.token_entry.cget("show") else "•")

    def save_pairing_token(self) -> None:
        token = self.token_var.get().strip()
        if len(token) < 8:
            messagebox.showerror("Код подключения", "Нужно минимум 8 символов.")
            return
        self.config["pairing_token"] = token
        try:
            save_config(self.config)
        except OSError as exc:
            messagebox.showerror("Ошибка", f"Не удалось сохранить config.json: {exc}")
            return
        self.log("Код подключения сохранён. Укажи такой же код в настройках Android.")

    def _start_listener(self) -> None:
        try:
            listener = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            listener.bind(("0.0.0.0", self.config["listen_port"]))
            listener.settimeout(1.0)
            self.listener = listener
        except OSError as exc:
            raise RuntimeError(
                f"Не удалось открыть UDP-порт {self.config['listen_port']}: {exc}"
            ) from exc

        threading.Thread(target=self._listen_loop, daemon=True).start()

    def _listen_loop(self) -> None:
        assert self.listener is not None
        while self.running:
            try:
                raw, address = self.listener.recvfrom(4096)
            except socket.timeout:
                continue
            except OSError:
                break

            try:
                data = json.loads(raw.decode("utf-8"))
                if not isinstance(data, dict):
                    continue
                if data.get("type") != "beacon" or data.get("demo") is not True:
                    continue
                name = data.get("name", "Терминал")
                if not isinstance(name, str):
                    name = "Терминал"
                self.events.put(("beacon", (address[0], name[:64])))
            except (UnicodeDecodeError, json.JSONDecodeError, ValueError):
                self.events.put(("log", "Пропущен некорректный UDP-пакет."))

    def _drain_events(self) -> None:
        if not self.running:
            return
        try:
            while True:
                event, payload = self.events.get_nowait()
                if event == "beacon":
                    ip, name = payload  # type: ignore[misc]
                    is_new = ip not in self.devices
                    self.devices[ip] = {
                        "name": name,
                        "last_seen": datetime.now(),
                    }
                    if is_new:
                        self.log(f"Найден терминал: {name} ({ip})")
                    self.refresh_list()
                elif event == "log":
                    self.log(str(payload))
        except queue.Empty:
            pass
        self.root.after(150, self._drain_events)

    def refresh_list(self) -> None:
        self.terminal_list.delete(0, tk.END)
        self.device_rows = sorted(self.devices.keys())
        now = datetime.now()
        stale = []
        for ip in self.device_rows:
            device = self.devices[ip]
            age = (now - device["last_seen"]).total_seconds()
            if age > 15:
                stale.append(ip)
                continue
            self.terminal_list.insert(tk.END, f"{device['name']}  ·  {ip}")
        for ip in stale:
            self.devices.pop(ip, None)
        self.device_rows = [ip for ip in self.device_rows if ip in self.devices]

    def selected_ip(self) -> str | None:
        selection = self.terminal_list.curselection()
        if not selection:
            messagebox.showwarning("Терминал", "Выбери найденный терминал слева.")
            return None
        visible_ips = [
            ip for ip in self.device_rows
            if (datetime.now() - self.devices[ip]["last_seen"]).total_seconds() <= 15
        ]
        index = selection[0]
        if index >= len(visible_ips):
            messagebox.showwarning("Терминал", "Список устройств обновился. Выбери терминал ещё раз.")
            return None
        return visible_ips[index]

    def _send_signed(self, ip: str, payload: dict, canonical: str) -> bool:
        token = self.token_var.get().strip()
        if len(token) < 8:
            messagebox.showerror("Код подключения", "Сохрани код подключения (минимум 8 символов).")
            return False
        payload["demo"] = True
        payload["signature"] = make_signature(token, canonical)
        encoded = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        try:
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sender:
                sender.settimeout(2.0)
                sender.sendto(encoded, (ip, self.config["command_port"]))
            self.log(f"Отправлена демо-команда {payload['type']} → {ip}")
            return True
        except OSError as exc:
            self.log(f"Ошибка отправки команды: {exc}")
            messagebox.showerror("Сеть", f"Не удалось отправить UDP-команду: {exc}")
            return False

    def create_order(self) -> None:
        ip = self.selected_ip()
        if not ip:
            return
        item_name = self.item_var.get().strip()[:80]
        if not item_name:
            messagebox.showerror("Заказ", "Введи название товара.")
            return
        try:
            quantity = int(self.quantity_var.get())
            unit_price = Decimal(self.price_var.get().replace(",", "."))
            if not 1 <= quantity <= 999:
                raise ValueError("Количество должно быть от 1 до 999")
            if not unit_price.is_finite() or not Decimal("0.01") <= unit_price <= Decimal("100000"):
                raise ValueError("Цена должна быть от 0.01 до 100000")
        except (ValueError, InvalidOperation) as exc:
            messagebox.showerror("Заказ", f"Проверь количество и цену. {exc}")
            return

        total = (unit_price * quantity).quantize(Decimal("0.01"))
        order_id = uuid.uuid4().hex[:12]
        amount_text = f"{total:.2f}"
        canonical = f"order|{order_id}|{amount_text}"
        payload = {
            "type": "order",
            "order_id": order_id,
            "amount": float(total),
            "item_name": item_name,
            "quantity": quantity,
            "unit_price": float(unit_price),
        }
        if self._send_signed(ip, payload, canonical):
            self.current_order_id = order_id
            self.current_order_var.set(f"Активный заказ: {order_id} · {amount_text} ₽ · ДЕМО")
            self.total_var.set(f"Итого: {amount_text} ₽")
            self.log(f"Создан демо-заказ: {item_name} × {quantity}, итого {amount_text} ₽")

    def send_demo_result(self, outcome: str) -> None:
        if outcome not in {"paid", "rejected"}:
            return
        if not self.current_order_id:
            messagebox.showwarning("Результат", "Сначала создай и отправь заказ.")
            return
        ip = self.selected_ip()
        if not ip:
            return
        canonical = f"demo_result|{self.current_order_id}|{outcome}"
        payload = {
            "type": "demo_result",
            "order_id": self.current_order_id,
            "outcome": outcome,
        }
        if self._send_signed(ip, payload, canonical):
            label = "зелёный демо-результат" if outcome == "paid" else "красный демо-результат"
            self.log(f"Отправлен {label}. Это не подтверждение оплаты и не списание денег.")

    def log(self, message: str) -> None:
        timestamp = datetime.now().strftime("%H:%M:%S")
        self.log_text.configure(state="normal")
        self.log_text.insert(tk.END, f"[{timestamp}] {message}\n")
        self.log_text.see(tk.END)
        self.log_text.configure(state="disabled")

    def close(self) -> None:
        self.running = False
        try:
            if self.listener is not None:
                self.listener.close()
        except OSError:
            pass
        self.root.destroy()


def main() -> None:
    root = tk.Tk()
    try:
        app = TerminalControlApp(root)
    except Exception as exc:
        messagebox.showerror("Не удалось запустить пульт", str(exc))
        root.destroy()
        return
    root.mainloop()


if __name__ == "__main__":
    main()
