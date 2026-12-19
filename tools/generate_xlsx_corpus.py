"""Generate the Dox Excel (M0) OOXML test corpus.

Writes 11 small .xlsx fixtures to app/src/test/resources/xlsx-corpus/ covering:
  01_basic_excel_style.xlsx    theme colors + tints, indexed colors, borders, cached <v>, calcChain
  02_openpyxl_no_cache.xlsx    openpyxl-generated workbook with uncached formulas & multiple sheets
  03_sheets_export_style.xlsx  tab colors, hidden sheet, non-sequential sheet rels (sheet3 first)
  04_libreoffice_style.xlsx    bool/error/str cell types, stale/omitted dimension, showGridLines=0
  05_merges_and_borders.xlsx   merges + thin/medium/thick/dashed/dotted/double borders
  06_frozen_panes.xlsx         frozen row+col pane & row-only pane
  07_dates_and_formats.xlsx    built-in 0-49, custom sections, [Red], [h]:mm:ss, serial 60, escapes
  08_date1904.xlsx             workbookPr date1904="1"
  09_hidden_rows_cols.xlsx     hidden rows/cols, custom heights/widths
  10_rtl_and_richtext.xlsx     rightToLeft="1", rich-text <si> runs, <rPh> phonetic runs
  11_shared_formulas.xlsx      <f t="shared" si="0"> with $ anchors, quotes, cross-sheet refs

Pass --large to also generate 12_large_200k_rows.xlsx in build/xlsx-corpus/.
"""

from __future__ import annotations

import argparse
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = ROOT / "app" / "src" / "test" / "resources" / "xlsx-corpus"
LARGE_OUT_DIR = ROOT / "build" / "xlsx-corpus"

THEME_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Office Theme">
  <a:themeElements>
    <a:clrScheme name="Office">
      <a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1>
      <a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1>
      <a:dk2><a:srgbClr val="44546A"/></a:dk2>
      <a:lt2><a:srgbClr val="E7E6E6"/></a:lt2>
      <a:accent1><a:srgbClr val="4472C4"/></a:accent1>
      <a:accent2><a:srgbClr val="ED7D31"/></a:accent2>
      <a:accent3><a:srgbClr val="A5A5A5"/></a:accent3>
      <a:accent4><a:srgbClr val="FFC000"/></a:accent4>
      <a:accent5><a:srgbClr val="5B9BD5"/></a:accent5>
      <a:accent6><a:srgbClr val="70AD47"/></a:accent6>
      <a:hlink><a:srgbClr val="0563C1"/></a:hlink>
      <a:folHlink><a:srgbClr val="954F72"/></a:folHlink>
    </a:clrScheme>
  </a:themeElements>
</a:theme>"""

ROOT_RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""


def write_xlsx(path: Path, parts: dict[str, str | bytes]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for name, data in parts.items():
            zf.writestr(name, data.encode("utf-8") if isinstance(data, str) else data)


def content_types(
    sheet_paths: list[str],
    has_shared_strings: bool = False,
    has_calc_chain: bool = False,
) -> str:
    overrides = [
        '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>',
        '<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>',
        '<Override PartName="/xl/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>',
    ]
    for sp in sheet_paths:
        overrides.append(
            f'<Override PartName="/{sp}" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>'
        )
    if has_shared_strings:
        overrides.append(
            '<Override PartName="/xl/sharedStrings.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml"/>'
        )
    if has_calc_chain:
        overrides.append(
            '<Override PartName="/xl/calcChain.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.calcChain+xml"/>'
        )
    return (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
        '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
        '<Default Extension="xml" ContentType="application/xml"/>'
        + "".join(overrides)
        + "</Types>"
    )


def workbook_rels(
    sheet_targets: list[tuple[str, str]],
    has_shared_strings: bool = False,
    has_calc_chain: bool = False,
) -> str:
    rels = [
        f'<Relationship Id="{rid}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="{target}"/>'
        for rid, target in sheet_targets
    ]
    rels.append(
        '<Relationship Id="rIdStyles" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>'
    )
    rels.append(
        '<Relationship Id="rIdTheme" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="theme/theme1.xml"/>'
    )
    if has_shared_strings:
        rels.append(
            '<Relationship Id="rIdStrings" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings" Target="sharedStrings.xml"/>'
        )
    if has_calc_chain:
        rels.append(
            '<Relationship Id="rIdCalc" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/calcChain" Target="calcChain.xml"/>'
        )
    return (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
        + "".join(rels)
        + "</Relationships>"
    )


BASIC_STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <numFmts count="1">
    <numFmt numFmtId="164" formatCode="$#,##0.00;[Red]($#,##0.00);&quot;-&quot;"/>
  </numFmts>
  <fonts count="3">
    <font><sz val="11"/><color theme="1"/><name val="Calibri"/></font>
    <font><b/><sz val="12"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
    <font><i/><sz val="10"/><color indexed="10"/><name val="Arial"/></font>
  </fonts>
  <fills count="4">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor theme="4" tint="-0.25"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor theme="4" tint="0.8"/></patternFill></fill>
  </fills>
  <borders count="2">
    <border><left/><right/><top/><bottom/><diagonal/></border>
    <border>
      <left style="thin"><color indexed="64"/></left>
      <right style="thin"><color indexed="64"/></right>
      <top style="medium"><color theme="4"/></top>
      <bottom style="double"><color rgb="FF333333"/></bottom>
    </border>
  </borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="4">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1">
      <alignment horizontal="center" vertical="center"/>
    </xf>
    <xf numFmtId="164" fontId="0" fillId="3" borderId="1" xfId="0" applyNumberFormat="1" applyFill="1" applyBorder="1"/>
    <xf numFmtId="10" fontId="2" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1"/>
  </cellXfs>
</styleSheet>"""


def make_01_basic_excel_style() -> None:
    wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="Summary" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""
    sst = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="4" uniqueCount="4">
  <si><t>Item</t></si>
  <si><t>Amount</t></si>
  <si><t>Margin</t></si>
  <si><t>Total</t></si>
</sst>"""
    sheet1 = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <dimension ref="A1:C4"/>
  <cols>
    <col min="1" max="1" width="18" customWidth="1"/>
    <col min="2" max="2" width="14" customWidth="1"/>
    <col min="3" max="3" width="12" customWidth="1"/>
  </cols>
  <sheetData>
    <row r="1" ht="24" customHeight="1">
      <c r="A1" s="1" t="s"><v>0</v></c>
      <c r="B1" s="1" t="s"><v>1</v></c>
      <c r="C1" s="1" t="s"><v>2</v></c>
    </row>
    <row r="2">
      <c r="A2" t="inlineStr"><is><t>Alpha</t></is></c>
      <c r="B2" s="2"><v>1250.5</v></c>
      <c r="C2" s="3"><v>0.235</v></c>
    </row>
    <row r="3">
      <c r="A3" t="inlineStr"><is><t>Beta</t></is></c>
      <c r="B3" s="2"><v>-400</v></c>
      <c r="C3" s="3"><v>0.12</v></c>
    </row>
    <row r="4">
      <c r="A4" s="1" t="s"><v>3</v></c>
      <c r="B4" s="2"><f>SUM(B2:B3)</f><v>850.5</v></c>
      <c r="C4" s="3"><f>AVERAGE(C2:C3)</f><v>0.1775</v></c>
    </row>
  </sheetData>
</worksheet>"""
    calc_chain = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<calcChain xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <c r="B4" i="1" l="1"/>
  <c r="C4" i="1"/>
</calcChain>"""
    write_xlsx(
        OUT_DIR / "01_basic_excel_style.xlsx",
        {
            "[Content_Types].xml": content_types(["xl/worksheets/sheet1.xml"], True, True),
            "_rels/.rels": ROOT_RELS,
            "xl/workbook.xml": wb,
            "xl/_rels/workbook.xml.rels": workbook_rels([("rId1", "worksheets/sheet1.xml")], True, True),
            "xl/styles.xml": BASIC_STYLES,
            "xl/theme/theme1.xml": THEME_XML,
            "xl/sharedStrings.xml": sst,
            "xl/calcChain.xml": calc_chain,
            "xl/worksheets/sheet1.xml": sheet1,
        },
    )


def make_02_openpyxl_no_cache() -> None:
    import openpyxl

    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = "Invoices"
    ws.append(["SKU", "Qty", "Price", "Subtotal"])
    for i in range(1, 11):
        ws.append([f"SKU-{i:03d}", i * 2, round(9.99 * i, 2), f"=B{i+1}*C{i+1}"])
    ws.append(["Total", "=SUM(B2:B11)", "", "=SUM(D2:D11)"])
    ws.freeze_panes = "A2"

    ws2 = wb.create_sheet("Notes")
    ws2["A1"] = "Generated with openpyxl (no cached formula values)"
    ws2["A2"] = "=1+2+3"
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    wb.save(OUT_DIR / "02_openpyxl_no_cache.xlsx")


def make_03_sheets_export_style() -> None:
    wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="FirstTab" sheetId="10" r:id="rId3"/>
    <sheet name="HiddenTab" sheetId="11" state="hidden" r:id="rId1"/>
    <sheet name="ThirdTab" sheetId="12" r:id="rId2"/>
  </sheets>
</workbook>"""
    styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="1"><font><sz val="10"/><name val="Arial"/></font></fonts>
  <fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
  <borders count="1"><border/></borders>
  <cellStyleXfs count="1"><xf/></cellStyleXfs>
  <cellXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/></cellXfs>
</styleSheet>"""
    s3 = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetPr><tabColor rgb="FF0F9D58"/></sheetPr>
  <sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Mapped via rId3 -> sheet3.xml</t></is></c></row></sheetData>
</worksheet>"""
    s1 = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetPr><tabColor rgb="FFDB4437"/></sheetPr>
  <sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>I am hidden</t></is></c></row></sheetData>
</worksheet>"""
    s2 = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetPr><tabColor theme="4" tint="0.4"/></sheetPr>
  <sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Mapped via rId2 -> sheet2.xml</t></is></c></row></sheetData>
</worksheet>"""
    write_xlsx(
        OUT_DIR / "03_sheets_export_style.xlsx",
        {
            "[Content_Types].xml": content_types(
                ["xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml", "xl/worksheets/sheet3.xml"]
            ),
            "_rels/.rels": ROOT_RELS,
            "xl/workbook.xml": wb,
            "xl/_rels/workbook.xml.rels": workbook_rels(
                [
                    ("rId1", "/xl/worksheets/sheet1.xml"),
                    ("rId2", "worksheets/sheet2.xml"),
                    ("rId3", "worksheets/sheet3.xml"),
                ]
            ),
            "xl/styles.xml": styles,
            "xl/theme/theme1.xml": THEME_XML,
            "xl/worksheets/sheet1.xml": s1,
            "xl/worksheets/sheet2.xml": s2,
            "xl/worksheets/sheet3.xml": s3,
        },
    )


def make_04_libreoffice_style() -> None:
    wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="Types" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""
    sheet = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetViews><sheetView workbookViewId="0" showGridLines="0"/></sheetViews>
  <dimension ref="A1:A1"/>
  <sheetData>
    <row r="1"><c r="A1" t="b"><v>1</v></c><c r="B1" t="b"><v>0</v></c></row>
    <row r="2"><c r="A2" t="e"><v>#DIV/0!</v></c><c r="B2" t="e"><v>#N/A</v></c></row>
    <row r="3"><c r="A3" t="str"><f>CONCAT("Hi ","LO")</f><v>Hi LO</v></c></row>
    <row r="4"><c r="A4" t="n"><v>42.5</v></c><c r="D4" t="inlineStr"><is><t>Beyond stale dimension</t></is></c></row>
  </sheetData>
</worksheet>"""
    write_xlsx(
        OUT_DIR / "04_libreoffice_style.xlsx",
        {
            "[Content_Types].xml": content_types(["xl/worksheets/sheet1.xml"]),
            "_rels/.rels": ROOT_RELS,
            "xl/workbook.xml": wb,
            "xl/_rels/workbook.xml.rels": workbook_rels([("rId1", "worksheets/sheet1.xml")]),
            "xl/styles.xml": BASIC_STYLES,
            "xl/theme/theme1.xml": THEME_XML,
            "xl/worksheets/sheet1.xml": sheet,
        },
    )


def make_05_merges_and_borders() -> None:
    wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="Merges" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""
    styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
  <fills count="3">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFE8F0FE"/></patternFill></fill>
  </fills>
  <borders count="5">
    <border/>
    <border><left style="thin"/><right style="thin"/><top style="thin"/><bottom style="thin"/></border>
    <border><left style="medium"/><right style="medium"/><top style="medium"/><bottom style="medium"/></border>
    <border><left style="dashed"/><right style="dotted"/><top style="double"/><bottom style="thick"/></border>
    <border><left style="dashDot"/><right style="dashDotDot"/><top style="hair"/><bottom style="mediumDashed"/></border>
  </borders>
  <cellStyleXfs count="1"><xf/></cellStyleXfs>
  <cellXfs count="5">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="0" fillId="2" borderId="1" xfId="0" applyFill="1" applyBorder="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="2" xfId="0" applyBorder="1"/>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="3" xfId="0" applyBorder="1"/>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="4" xfId="0" applyBorder="1"/>
  </cellXfs>
</styleSheet>"""
    sheet = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <dimension ref="A1:E6"/>
  <sheetData>
    <row r="1"><c r="A1" s="1" t="inlineStr"><is><t>Header A1:C2</t></is></c><c r="D1" s="2" t="inlineStr"><is><t>Tall D1:D4</t></is></c></row>
    <row r="3"><c r="A3" s="3" t="inlineStr"><is><t>Dashed/Double</t></is></c><c r="B3" s="4" t="inlineStr"><is><t>DashDot/Hair</t></is></c></row>
    <row r="5"><c r="A5" s="2" t="inlineStr"><is><t>Footer A5:E5</t></is></c></row>
  </sheetData>
  <mergeCells count="3">
    <mergeCell ref="A1:C2"/>
    <mergeCell ref="D1:D4"/>
    <mergeCell ref="A5:E5"/>
  </mergeCells>
</worksheet>"""
    write_xlsx(
        OUT_DIR / "05_merges_and_borders.xlsx",
        {
            "[Content_Types].xml": content_types(["xl/worksheets/sheet1.xml"]),
            "_rels/.rels": ROOT_RELS,
            "xl/workbook.xml": wb,
            "xl/_rels/workbook.xml.rels": workbook_rels([("rId1", "worksheets/sheet1.xml")]),
            "xl/styles.xml": styles,
            "xl/theme/theme1.xml": THEME_XML,
            "xl/worksheets/sheet1.xml": sheet,
        },
    )


def make_06_frozen_panes() -> None:
    wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="RowAndCol" sheetId="1" r:id="rId1"/>
    <sheet name="RowOnly" sheetId="2" r:id="rId2"/>
  </sheets>
</workbook>"""
    rows = "".join(
        f'<row r="{r}">'
        + "".join(f'<c r="{chr(64+c)}{r}"><v>{r*100+c}</v></c>' for c in range(1, 10))
        + "</row>"
        for r in range(1, 31)
    )
    s1 = f"""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetViews>
    <sheetView tabSelected="1" workbookViewId="0">
      <pane xSplit="2" ySplit="1" topLeftCell="C2" activePane="bottomRight" state="frozen"/>
    </sheetView>
  </sheetViews>
  <sheetData>{rows}</sheetData>
</worksheet>"""
    s2 = f"""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetViews>
    <sheetView workbookViewId="0">
      <pane ySplit="2" topLeftCell="A3" activePane="bottomLeft" state="frozen"/>
    </sheetView>
  </sheetViews>
  <sheetData>{rows}</sheetData>
</worksheet>"""
    write_xlsx(
        OUT_DIR / "06_frozen_panes.xlsx",
        {
            "[Content_Types].xml": content_types(["xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml"]),
            "_rels/.rels": ROOT_RELS,
            "xl/workbook.xml": wb,
            "xl/_rels/workbook.xml.rels": workbook_rels(
                [("rId1", "worksheets/sheet1.xml"), ("rId2", "worksheets/sheet2.xml")]
            ),
            "xl/styles.xml": BASIC_STYLES,
            "xl/theme/theme1.xml": THEME_XML,
            "xl/worksheets/sheet1.xml": s1,
            "xl/worksheets/sheet2.xml": s2,
        },
    )


def make_07_dates_and_formats() -> None:
    wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="Formats" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""
    styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <numFmts count="5">
    <numFmt numFmtId="164" formatCode="#,##0.00;[Red](#,##0.00);&quot;-&quot;"/>
    <numFmt numFmtId="165" formatCode="[h]:mm:ss"/>
    <numFmt numFmtId="166" formatCode="&quot;USD &quot;#,##0.00"/>
    <numFmt numFmtId="167" formatCode="yyyy-mm-dd"/>
    <numFmt numFmtId="168" formatCode="# ?/?"/>
  </numFmts>
  <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
  <fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
  <borders count="1"><border/></borders>
  <cellStyleXfs count="1"><xf/></cellStyleXfs>
  <cellXfs count="10">
    <xf numFmtId="0"/>
    <xf numFmtId="14" applyNumberFormat="1"/>
    <xf numFmtId="10" applyNumberFormat="1"/>
    <xf numFmtId="11" applyNumberFormat="1"/>
    <xf numFmtId="49" applyNumberFormat="1"/>
    <xf numFmtId="164" applyNumberFormat="1"/>
    <xf numFmtId="165" applyNumberFormat="1"/>
    <xf numFmtId="166" applyNumberFormat="1"/>
    <xf numFmtId="167" applyNumberFormat="1"/>
    <xf numFmtId="168" applyNumberFormat="1"/>
  </cellXfs>
</styleSheet>"""
    sheet = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>
    <row r="1"><c r="A1" s="1"><v>60</v></c><c r="B1" s="8"><v>45645</v></c></row>
    <row r="2"><c r="A2" s="2"><v>0.425</v></c><c r="B2" s="3"><v>123456.789</v></c></row>
    <row r="3"><c r="A3" s="5"><v>-1234.5</v></c><c r="B3" s="5"><v>0</v></c></row>
    <row r="4"><c r="A4" s="6"><v>1.5</v></c><c r="B4" s="7"><v>99.9</v></c></row>
    <row r="5"><c r="A5" s="9"><v>3.25</v></c><c r="B5" s="4" t="inlineStr"><is><t>00123</t></is></c></row>
  </sheetData>
</worksheet>"""
    write_xlsx(
        OUT_DIR / "07_dates_and_formats.xlsx",
        {
            "[Content_Types].xml": content_types(["xl/worksheets/sheet1.xml"]),
            "_rels/.rels": ROOT_RELS,
            "xl/workbook.xml": wb,
            "xl/_rels/workbook.xml.rels": workbook_rels([("rId1", "worksheets/sheet1.xml")]),
            "xl/styles.xml": styles,
            "xl/theme/theme1.xml": THEME_XML,
            "xl/worksheets/sheet1.xml": sheet,
        },
    )


def make_08_date1904() -> None:
    wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <workbookPr date1904="1"/>
  <sheets><sheet name="Mac1904" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""
    styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
  <fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
  <borders count="1"><border/></borders>
  <cellStyleXfs count="1"><xf/></cellStyleXfs>
  <cellXfs count="2">
    <xf numFmtId="0"/>
    <xf numFmtId="14" applyNumberFormat="1"/>
  </cellXfs>
</styleSheet>"""
    sheet = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>
    <row r="1"><c r="A1" s="1"><v>0</v></c><c r="B1" s="1"><v>44183</v></c></row>
  </sheetData>
</worksheet>"""
    write_xlsx(
        OUT_DIR / "08_date1904.xlsx",
        {
            "[Content_Types].xml": content_types(["xl/worksheets/sheet1.xml"]),
            "_rels/.rels": ROOT_RELS,
            "xl/workbook.xml": wb,
            "xl/_rels/workbook.xml.rels": workbook_rels([("rId1", "worksheets/sheet1.xml")]),
            "xl/styles.xml": styles,
            "xl/theme/theme1.xml": THEME_XML,
            "xl/worksheets/sheet1.xml": sheet,
        },
    )


def make_09_hidden_rows_cols() -> None:
    wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="Hidden" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""
    sheet = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <cols>
    <col min="2" max="2" width="10" hidden="1"/>
    <col min="3" max="3" width="32" customWidth="1"/>
  </cols>
  <sheetData>
    <row r="1" ht="30" customHeight="1"><c r="A1" t="inlineStr"><is><t>Tall Row</t></is></c><c r="C1" t="inlineStr"><is><t>Wide Col C</t></is></c></row>
    <row r="2" hidden="1"><c r="A2" t="inlineStr"><is><t>Hidden Row</t></is></c></row>
    <row r="3" ht="18" customHeight="1"><c r="A3" t="inlineStr"><is><t>Visible Row 3</t></is></c></row>
  </sheetData>
</worksheet>"""
    write_xlsx(
        OUT_DIR / "09_hidden_rows_cols.xlsx",
        {
            "[Content_Types].xml": content_types(["xl/worksheets/sheet1.xml"]),
            "_rels/.rels": ROOT_RELS,
            "xl/workbook.xml": wb,
            "xl/_rels/workbook.xml.rels": workbook_rels([("rId1", "worksheets/sheet1.xml")]),
            "xl/styles.xml": BASIC_STYLES,
            "xl/theme/theme1.xml": THEME_XML,
            "xl/worksheets/sheet1.xml": sheet,
        },
    )


def make_10_rtl_and_richtext() -> None:
    wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="RTL" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""
    sst = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="3" uniqueCount="3">
  <si>
    <r><t xml:space="preserve">Bold </t></r>
    <r><rPr><b/><color rgb="FFFF0000"/></rPr><t>Red</t></r>
  </si>
  <si>
    <t>東京</t>
    <rPh sb="0" eb="2"><t>トウキョウ</t></rPh>
    <phoneticPr fontId="0"/>
  </si>
  <si><t>مرحبا بالعالم</t></si>
</sst>"""
    sheet = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetViews><sheetView rightToLeft="1" workbookViewId="0"/></sheetViews>
  <sheetData>
    <row r="1"><c r="A1" t="s"><v>0</v></c></row>
    <row r="2"><c r="A2" t="s"><v>1</v></c></row>
    <row r="3"><c r="A3" t="s"><v>2</v></c></row>
  </sheetData>
</worksheet>"""
    write_xlsx(
        OUT_DIR / "10_rtl_and_richtext.xlsx",
        {
            "[Content_Types].xml": content_types(["xl/worksheets/sheet1.xml"], True),
            "_rels/.rels": ROOT_RELS,
            "xl/workbook.xml": wb,
            "xl/_rels/workbook.xml.rels": workbook_rels([("rId1", "worksheets/sheet1.xml")], True),
            "xl/styles.xml": BASIC_STYLES,
            "xl/theme/theme1.xml": THEME_XML,
            "xl/sharedStrings.xml": sst,
            "xl/worksheets/sheet1.xml": sheet,
        },
    )


def make_11_shared_formulas() -> None:
    wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="Data" sheetId="1" r:id="rId1"/>
    <sheet name="Summary" sheetId="2" r:id="rId2"/>
  </sheets>
</workbook>"""
    rows = ['<row r="1"><c r="D1"><v>10</v></c></row>']
    for r in range(2, 16):
        if r == 2:
            f0 = '<f t="shared" ref="C2:C15" si="0">A2*B2+$D$1</f>'
            f1 = '<f t="shared" ref="E2:E15" si="1">IF(A2&gt;3,"A1",Summary!$A$1)</f>'
        else:
            f0 = '<f t="shared" si="0"/>'
            f1 = '<f t="shared" si="1"/>'
        val0 = r * (r + 1) + 10
        val1 = "A1" if r > 3 else "100"
        rows.append(
            f'<row r="{r}">'
            f'<c r="A{r}"><v>{r}</v></c>'
            f'<c r="B{r}"><v>{r+1}</v></c>'
            f'<c r="C{r}">{f0}<v>{val0}</v></c>'
            f'<c r="E{r}" t="str">{f1}<v>{val1}</v></c>'
            f"</row>"
        )
    s1 = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">'
        "<sheetData>" + "".join(rows) + "</sheetData></worksheet>"
    )
    s2 = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">'
        '<sheetData><row r="1"><c r="A1"><v>100</v></c></row></sheetData></worksheet>'
    )
    write_xlsx(
        OUT_DIR / "11_shared_formulas.xlsx",
        {
            "[Content_Types].xml": content_types(["xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml"]),
            "_rels/.rels": ROOT_RELS,
            "xl/workbook.xml": wb,
            "xl/_rels/workbook.xml.rels": workbook_rels(
                [("rId1", "worksheets/sheet1.xml"), ("rId2", "worksheets/sheet2.xml")]
            ),
            "xl/styles.xml": BASIC_STYLES,
            "xl/theme/theme1.xml": THEME_XML,
            "xl/worksheets/sheet1.xml": s1,
            "xl/worksheets/sheet2.xml": s2,
        },
    )


def make_12_large_200k_rows() -> None:
    path = LARGE_OUT_DIR / "12_large_200k_rows.xlsx"
    path.parent.mkdir(parents=True, exist_ok=True)
    wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="Big200k" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""
    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("[Content_Types].xml", content_types(["xl/worksheets/sheet1.xml"]))
        zf.writestr("_rels/.rels", ROOT_RELS)
        zf.writestr("xl/workbook.xml", wb)
        zf.writestr("xl/_rels/workbook.xml.rels", workbook_rels([("rId1", "worksheets/sheet1.xml")]))
        zf.writestr("xl/styles.xml", BASIC_STYLES)
        zf.writestr("xl/theme/theme1.xml", THEME_XML)
        with zf.open("xl/worksheets/sheet1.xml", "w") as out:
            out.write(
                b'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                b'<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">'
                b'<dimension ref="A1:E200000"/><sheetData>'
            )
            chunk = []
            for r in range(1, 200_001):
                chunk.append(
                    f'<row r="{r}">'
                    f'<c r="A{r}"><v>{r}</v></c>'
                    f'<c r="B{r}"><v>{r * 1.5:.2f}</v></c>'
                    f'<c r="C{r}"><v>{r % 1000}</v></c>'
                    f'<c r="D{r}" t="inlineStr"><is><t>Row {r}</t></is></c>'
                    f'<c r="E{r}"><v>{(r * 7) % 997}</v></c>'
                    f"</row>"
                )
                if len(chunk) >= 2000:
                    out.write("".join(chunk).encode("utf-8"))
                    chunk.clear()
            if chunk:
                out.write("".join(chunk).encode("utf-8"))
            out.write(b"</sheetData></worksheet>")
    print(f"Wrote {path} ({path.stat().st_size / 1024 / 1024:.2f} MB)")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--large", action="store_true", help="Also generate 12_large_200k_rows.xlsx")
    args = parser.parse_args()

    make_01_basic_excel_style()
    make_02_openpyxl_no_cache()
    make_03_sheets_export_style()
    make_04_libreoffice_style()
    make_05_merges_and_borders()
    make_06_frozen_panes()
    make_07_dates_and_formats()
    make_08_date1904()
    make_09_hidden_rows_cols()
    make_10_rtl_and_richtext()
    make_11_shared_formulas()
    print(f"Generated 11 corpus fixtures in {OUT_DIR}")
    for p in sorted(OUT_DIR.glob("*.xlsx")):
        print(f"  {p.name} ({p.stat().st_size:,} bytes)")

    if args.large:
        make_12_large_200k_rows()


if __name__ == "__main__":
    main()
