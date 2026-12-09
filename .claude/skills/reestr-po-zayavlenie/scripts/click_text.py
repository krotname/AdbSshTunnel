# -*- coding: utf-8 -*-
"""Настоящий клик мышью по элементу с заданным текстом (портал реестра).

JS-клик по кастомным виджетам портала часто не срабатывает: обработчики висят
на mousedown/mouseup конкретного вложенного узла.

Usage: python click_text.py "<текст>" [--match URL_PART] [--nth N]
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

    def close(self):
        self.ws.close()


LOCATE = """
(() => {
  const text = %s;
  const nth = %d;
  const all = [...document.querySelectorAll('a,button,div,span,li,label')]
    .filter(e => (e.innerText || '').trim() === text && e.offsetParent !== null);
  // самый глубокий узел с этим текстом
  const deepest = all.filter(e => !all.some(other => other !== e && e.contains(other)));
  const el = deepest[nth] || all[nth];
  if (!el) return null;
  el.scrollIntoView({block: 'center'});
  const r = el.getBoundingClientRect();
  return {x: r.x + r.width / 2, y: r.y + r.height / 2, tag: el.tagName,
          cls: (el.className || '').slice(0, 60)};
})()
"""


def main():
    args = sys.argv[1:]
    match = DEFAULT_MATCH
    nth = 0
    if "--match" in args:
        i = args.index("--match")
        match = args[i + 1]
        del args[i:i + 2]
    if "--nth" in args:
        i = args.index("--nth")
        nth = int(args[i + 1])
        del args[i:i + 2]
    text = args[0]

    s = Session(find_page(match))
    try:
        try:
            s.call("Page.bringToFront")
        except RuntimeError:
            pass
        time.sleep(0.3)
        pos = s.evaluate(LOCATE % (json.dumps(text, ensure_ascii=False), nth))
        if not pos:
            raise SystemExit("Элемент не найден: " + text)
        time.sleep(0.3)
        for kind in ("mouseMoved", "mousePressed", "mouseReleased"):
            params = {"type": kind, "x": pos["x"], "y": pos["y"], "button": "left",
                      "clickCount": 1 if kind != "mouseMoved" else 0}
            s.call("Input.dispatchMouseEvent", **params)
            time.sleep(0.05)
        print("CLICKED %s.%s at %.0f,%.0f" % (pos["tag"], pos["cls"], pos["x"], pos["y"]))
    finally:
        s.close()


if __name__ == "__main__":
    main()
