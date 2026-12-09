# -*- coding: utf-8 -*-
"""Управление вкладкой реестра ПО через Chrome DevTools Protocol (порт 9222).

Нужен, потому что браузерный MCP-плагин не даёт прикреплять файлы
(`only files the user has shared with this session`), а портал реестра —
это сплошные кастомные виджеты, которые надо дёргать точечно.

Команды:
    python cdp.py goto <url>                     — открыть URL в найденной вкладке
    python cdp.py step                           — напечатать текущий шаг (N/13)
    python cdp.py eval "<js>"                    — выполнить JS, напечатать результат
    python cdp.py eval -f script.js              — то же из файла
    python cdp.py upload "<css>" <файл> [ещё...] — прикрепить файлы к input[type=file]
    python cdp.py click "<текст кнопки>"         — нажать кнопку формы (Сохранить/Дальше/Назад)

Все команды работают с первой вкладкой, чей URL содержит --match
(по умолчанию `reestr.digital.gov.ru/personal/applicant`).

Запускать с PYTHONUTF8=1, иначе кириллица в выводе падает на cp1251.
"""
import argparse
import json
import sys
import urllib.request

import websocket  # websocket-client

CDP = "http://127.0.0.1:9222"
DEFAULT_MATCH = "reestr.digital.gov.ru/personal/applicant"


def find_page(match):
    pages = json.load(urllib.request.urlopen(CDP + "/json/list", timeout=10))
    for p in pages:
        if p.get("type") == "page" and match in p.get("url", "") and "notice" not in p.get("url", ""):
            return p
    raise SystemExit("Вкладка не найдена. Открытые страницы:\n" +
                     "\n".join(p.get("url", "") for p in pages if p.get("type") == "page"))


class Session:
    def __init__(self, page):
        self.ws = websocket.create_connection(page["webSocketDebuggerUrl"], timeout=90,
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
        r = self.call("Runtime.evaluate", expression=expr, returnByValue=True,
                      awaitPromise=True, userGesture=True)
        if "exceptionDetails" in r:
            raise SystemExit("JS EXCEPTION: " +
                             json.dumps(r["exceptionDetails"], ensure_ascii=False)[:600])
        return r.get("result", {}).get("value")

    def close(self):
        try:
            self.ws.close()
        except Exception:
            pass


CLICK_JS = """(() => {
  const forms = document.querySelectorAll('form');
  const f = forms[forms.length - 1];
  const b = [...f.querySelectorAll('div,button')]
      .find(e => e.children.length === 0 && e.textContent.trim() === %s);
  if (!b) return 'NO_BUTTON';
  b.click();
  return 'CLICKED';
})()"""

STEP_JS = "(document.body.innerText.match(/\\d+\\/13/)||[''])[0]"


def main():
    ap = argparse.ArgumentParser(add_help=False)
    ap.add_argument("cmd", choices=["goto", "step", "eval", "upload", "click"])
    ap.add_argument("args", nargs="*")
    ap.add_argument("--match", default=DEFAULT_MATCH)
    ns = ap.parse_args()

    page = find_page(ns.match)
    s = Session(page)
    try:
        if ns.cmd == "goto":
            s.call("Page.navigate", url=ns.args[0])
            print("navigated")
        elif ns.cmd == "step":
            print(s.evaluate(STEP_JS))
        elif ns.cmd == "eval":
            expr = (open(ns.args[1], encoding="utf-8").read()
                    if ns.args[0] == "-f" else ns.args[0])
            v = s.evaluate(expr)
            print(v if isinstance(v, str) else json.dumps(v, ensure_ascii=False))
        elif ns.cmd == "click":
            print(s.evaluate(CLICK_JS % json.dumps(ns.args[0], ensure_ascii=False)))
        elif ns.cmd == "upload":
            selector, files = ns.args[0], ns.args[1:]
            if not files:
                raise SystemExit("Не переданы файлы")
            s.call("DOM.enable")
            doc = s.call("DOM.getDocument", depth=-1, pierce=True)
            node = s.call("DOM.querySelector", nodeId=doc["root"]["nodeId"], selector=selector)
            if not node.get("nodeId"):
                raise SystemExit("Элемент не найден: " + selector)
            s.call("DOM.setFileInputFiles", nodeId=node["nodeId"], files=list(files))
            print("OK: %s <- %s" % (selector, "; ".join(f.replace("\\", "/").rsplit("/", 1)[-1]
                                                        for f in files)))
    finally:
        s.close()


if __name__ == "__main__":
    main()
