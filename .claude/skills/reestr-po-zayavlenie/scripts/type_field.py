# -*- coding: utf-8 -*-
"""Ввод текста в поле портала реестра настоящими клавишами через CDP.

Нужен для полей с маской (телефон, email): установка value через JS
превращает значение в «_@_.__».

Usage: python type_field.py "<css selector>" "<text>" [--match URL_PART]
"""
import json
import sys
import time
import urllib.request

import websocket

CDP = "http://127.0.0.1:9222"
DEFAULT_MATCH = "reestr.digital.gov.ru/personal/applicant"


def find_page(match):
    pages = json.load(urllib.request.urlopen(CDP + "/json/list", timeout=10))
    for p in pages:
        if p.get("type") == "page" and match in p.get("url", "") and "notice" not in p.get("url", ""):
            return p
    raise SystemExit("Вкладка не найдена")


class Session:
    def __init__(self, page):
        self.ws = websocket.create_connection(page["webSocketDebuggerUrl"], timeout=60,
                                              suppress_origin=True)
        self.i = 0

    def call(self, method, **params):
        self.i += 1
        self.ws.send(json.dumps({"id": self.i, "method": method, "params": params}))
        while True:
            msg = json.loads(self.ws.recv())
            if msg.get("id") == self.i:
                if "error" in msg:
                    raise RuntimeError("%s: %s" % (method, msg["error"]))
                return msg.get("result", {})

    def evaluate(self, expr):
        r = self.call("Runtime.evaluate", expression=expr, returnByValue=True, awaitPromise=True,
                      userGesture=True)
        if "exceptionDetails" in r:
            raise RuntimeError("JS: %s" % json.dumps(r["exceptionDetails"], ensure_ascii=False))
        return r.get("result", {}).get("value")

    def key(self, char):
        for kind in ("keyDown", "char", "keyUp"):
            params = {"type": kind, "text": char, "key": char}
            if kind == "char":
                params["unmodifiedText"] = char
            self.call("Input.dispatchKeyEvent", **params)
            time.sleep(0.01)

    def close(self):
        self.ws.close()


def main():
    args = [a for a in sys.argv[1:]]
    match = DEFAULT_MATCH
    if "--match" in args:
        i = args.index("--match")
        match = args[i + 1]
        del args[i:i + 2]
    selector, text = args[0], args[1]

    s = Session(find_page(match))
    try:
        try:
            s.call("Page.bringToFront")
        except RuntimeError:
            pass
        focused = s.evaluate(
            "(() => { const el = document.querySelector(%s);"
            " if (!el) return 'no element';"
            " el.focus(); el.setSelectionRange && el.setSelectionRange(el.value.length, el.value.length);"
            " return 'focused'; })()" % json.dumps(selector)
        )
        if focused != "focused":
            raise SystemExit(focused)
        # Очистка клавишами: программная очистка ломает маску телефона.
        for _ in range(16):
            for kind in ("keyDown", "keyUp"):
                s.call("Input.dispatchKeyEvent", type=kind, key="Backspace",
                       windowsVirtualKeyCode=8, nativeVirtualKeyCode=8)
        for ch in text:
            s.key(ch)
        value = s.evaluate("document.querySelector(%s).value" % json.dumps(selector))
        if not value:
            s.call("Input.insertText", text=text)
            time.sleep(0.2)
            value = s.evaluate("document.querySelector(%s).value" % json.dumps(selector))
        print("OK: %s = %s" % (selector, value))
    finally:
        s.close()


if __name__ == "__main__":
    main()
