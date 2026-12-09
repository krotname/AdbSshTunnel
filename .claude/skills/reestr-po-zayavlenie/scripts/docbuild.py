# -*- coding: utf-8 -*-
"""Общие стили и помощники для сборки PDF-документации «Ломть LMS»."""
import os
from reportlab.lib import colors
from reportlab.lib.enums import TA_JUSTIFY, TA_CENTER, TA_RIGHT
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.units import mm
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import (SimpleDocTemplate, Paragraph, Spacer, Table,
                                TableStyle)

FONTS = r"C:\Windows\Fonts"
pdfmetrics.registerFont(TTFont("TNR", os.path.join(FONTS, "times.ttf")))
pdfmetrics.registerFont(TTFont("TNR-Bold", os.path.join(FONTS, "timesbd.ttf")))
pdfmetrics.registerFont(TTFont("Mono", os.path.join(FONTS, "consola.ttf")))
pdfmetrics.registerFontFamily("TNR", normal="TNR", bold="TNR-Bold")

import os as _os
# Каталог для готовых PDF. Переопределяется переменной окружения REESTR_OUTDIR.
OUTDIR = _os.environ.get("REESTR_OUTDIR", r"C:\Users\KRT\Downloads\Реестр ПО")
_os.makedirs(OUTDIR, exist_ok=True)

body = ParagraphStyle("body", fontName="TNR", fontSize=11.5, leading=15,
                      alignment=TA_JUSTIFY, spaceAfter=4)
head = ParagraphStyle("head", parent=body, alignment=TA_RIGHT, spaceAfter=0)
title = ParagraphStyle("title", fontName="TNR-Bold", fontSize=13, leading=17,
                       alignment=TA_CENTER, spaceBefore=8, spaceAfter=10)
h2 = ParagraphStyle("h2", fontName="TNR-Bold", fontSize=12, leading=15,
                    spaceBefore=10, spaceAfter=4)
h3 = ParagraphStyle("h3", fontName="TNR-Bold", fontSize=11.5, leading=14,
                    spaceBefore=7, spaceAfter=3)
cell = ParagraphStyle("cell", fontName="TNR", fontSize=10.5, leading=13.5,
                      alignment=TA_JUSTIFY)
cellb = ParagraphStyle("cellb", parent=cell, fontName="TNR-Bold")
li = ParagraphStyle("li", parent=body, leftIndent=8 * mm, spaceAfter=3)
code = ParagraphStyle("code", fontName="Mono", fontSize=9, leading=12,
                      leftIndent=6 * mm, spaceBefore=3, spaceAfter=5,
                      backColor=colors.HexColor("#F4F4F4"), borderPadding=4)


def P(t, s=body):
    return Paragraph(t, s)


def M(t):
    return '<font name="Mono" size="10">%s</font>' % t


def table(rows, widths=(58 * mm, 116 * mm), header=None):
    data = []
    if header:
        data.append([P(header[0], cellb), P(header[1], cellb)])
    for k, v in rows:
        data.append([P(k, cell), P(v, cell)])
    t = Table(data, colWidths=list(widths), repeatRows=1 if header else 0)
    st = [("GRID", (0, 0), (-1, -1), 0.6, colors.black),
          ("VALIGN", (0, 0), (-1, -1), "TOP"),
          ("LEFTPADDING", (0, 0), (-1, -1), 4), ("RIGHTPADDING", (0, 0), (-1, -1), 4),
          ("TOPPADDING", (0, 0), (-1, -1), 3), ("BOTTOMPADDING", (0, 0), (-1, -1), 3)]
    if header:
        st.append(("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#EFEFEF")))
    t.setStyle(TableStyle(st))
    return t


def bullets(items, ordered=False):
    out = []
    for i, x in enumerate(items, 1):
        marker = ("%d. " % i) if ordered else "— "
        out.append(Paragraph(marker + x, li))
    return out


def pre(text):
    esc = (text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
           .replace("\n", "<br/>"))
    return Paragraph(esc, code)


def approval():
    return [P("УТВЕРЖДАЮ", head), P("Индивидуальный предприниматель", head),
            P("Овчаренко Андрей Александрович", head),
            P("«___» __________ 2026 г.", head), Spacer(1, 8 * mm)]


def signature():
    t = Table([[P("Индивидуальный предприниматель<br/>Овчаренко Андрей Александрович", body),
                P("______________________ / А. А. Овчаренко /",
                  ParagraphStyle("r", parent=body, alignment=TA_RIGHT))]],
              colWidths=[85 * mm, 89 * mm])
    t.setStyle(TableStyle([("VALIGN", (0, 0), (-1, -1), "BOTTOM"),
                           ("LEFTPADDING", (0, 0), (-1, -1), 0),
                           ("RIGHTPADDING", (0, 0), (-1, -1), 0)]))
    return [Spacer(1, 10 * mm), t]


def build(filename, story):
    path = os.path.join(OUTDIR, filename)
    SimpleDocTemplate(path, pagesize=A4, leftMargin=20 * mm, rightMargin=16 * mm,
                      topMargin=18 * mm, bottomMargin=18 * mm,
                      title=os.path.splitext(filename)[0],
                      author="ИП Овчаренко А. А.").build(story)
    print("OK:", filename, os.path.getsize(path), "bytes")
    return path


# Шапка «Сведения о ПО» для документов. Заполняется под конкретный продукт.
def product(name, version, instance, docs, license_="GNU General Public License версии 3",
            owner="ИП Овчаренко Андрей Александрович, ИНН 611602008192, ОГРНИП 318619600238627"):
    return [
        ("Наименование программного обеспечения", name),
        ("Версия", version),
        ("Правообладатель", owner),
        ("Экземпляр для проверки", instance),
        ("Документация в сети «Интернет»", docs),
        ("Лицензия", license_),
    ]
