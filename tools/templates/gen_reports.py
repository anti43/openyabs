#!/usr/bin/env python3
"""
Generates dedicated demo ODT templates for YaBS report/list views and
expense/revenue detail sheets, matching the styling and structure of demo-09.odt.

Outputs to:
  - src/main/resources/extra/templates/demo-XX.odt
  - tools/templates/Demo-XX-<Name>.odt
"""
import io
import os
import re
import xml.dom.minidom
import zipfile

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
RES_OUT = os.path.join(REPO, 'src', 'main', 'resources', 'extra', 'templates')
DL_OUT = os.path.join(REPO, 'tools', 'templates')
BASE_LANDSCAPE = os.path.join(RES_OUT, 'demo-09.odt')
LOGO_PATH = os.path.join(os.path.dirname(__file__), 'logo.png')


def esc(s):
    return s.replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;')


def ph(name):
    return '<text:placeholder text:placeholder-type="text">&lt;%s&gt;</text:placeholder>' % esc(name)


def cell(style, para, content=''):
    return (
        '<table:table-cell table:style-name="%s" office:value-type="string">'
        '<text:p text:style-name="%s">%s</text:p></table:table-cell>'
        % (style, para, content)
    )


def load_base(path):
    with zipfile.ZipFile(path, 'r') as z:
        files = {n: z.read(n) for n in z.namelist()}
    return files


def set_page_layout(styles_xml, portrait=False):
    m = re.search(r'(<style:page-layout style:name="Mpm1">\s*<style:page-layout-properties )([^>]*)>', styles_xml)
    if not m:
        return styles_xml
    props = m.group(2)
    if portrait:
        props = re.sub(r'fo:page-width="[^"]*"', 'fo:page-width="21cm"', props)
        props = re.sub(r'fo:page-height="[^"]*"', 'fo:page-height="29.7cm"', props)
        props = props.replace('style:print-orientation="landscape"', 'style:print-orientation="portrait"')
        props = re.sub(r'fo:margin-(top|bottom|left|right)="[^"]*"', lambda x: 'fo:margin-%s="1.8cm"' % x.group(1), props)
    else:
        props = re.sub(r'fo:page-width="[^"]*"', 'fo:page-width="29.7cm"', props)
        props = re.sub(r'fo:page-height="[^"]*"', 'fo:page-height="21cm"', props)
        props = props.replace('style:print-orientation="portrait"', 'style:print-orientation="landscape"')
        props = re.sub(r'fo:margin-(top|bottom|left|right)="[^"]*"', lambda x: 'fo:margin-%s="1.5cm"' % x.group(1), props)
    return styles_xml[:m.start()] + m.group(1) + props + '>' + styles_xml[m.end():]


def build_styles(table_width, cols, sum_blocks=None, portrait=False):
    col_styles = ''.join(
        '<style:style style:name="RT.%d" style:family="table-column">'
        '<style:table-column-properties style:column-width="%.2fcm"/></style:style>' % (i, w)
        for i, (_, w, _) in enumerate(cols)
    )
    sum_styles = ''
    if sum_blocks:
        n_blocks = len(sum_blocks)
        block_w = table_width / n_blocks
        k_w = block_w * 0.56
        v_w = block_w * 0.44
        sum_styles = (
            '<style:style style:name="RSumT" style:family="table">'
            '<style:table-properties style:width="%.2fcm" fo:margin-top="0.4cm" table:align="left"/></style:style>'
            '<style:style style:name="RSumT.K" style:family="table-column">'
            '<style:table-column-properties style:column-width="%.3fcm"/></style:style>'
            '<style:style style:name="RSumT.V" style:family="table-column">'
            '<style:table-column-properties style:column-width="%.3fcm"/></style:style>'
            % (table_width, k_w, v_w)
        )
    detail_styles = (
        '<style:style style:name="DT" style:family="table">'
        '<style:table-properties style:width="%.2fcm" fo:margin-top="0.25cm" table:align="left"/></style:style>'
        '<style:style style:name="DT.A" style:family="table-column">'
        '<style:table-column-properties style:column-width="4.8cm"/></style:style>'
        '<style:style style:name="DT.B" style:family="table-column">'
        '<style:table-column-properties style:column-width="%.2fcm"/></style:style>'
        '<style:style style:name="DT.C" style:family="table-cell">'
        '<style:table-cell-properties fo:padding="0.1cm" fo:border-bottom="0.5pt solid #dddddd" '
        'fo:border-top="none" fo:border-left="none" fo:border-right="none"/></style:style>'
        % (table_width, table_width - 4.8)
    )
    info_w = 17.4 if portrait else 16.0
    return (
        '<style:style style:name="RTitle" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:paragraph-properties fo:margin-top="0.2cm" fo:margin-bottom="0.08cm"/>'
        '<style:text-properties style:font-name="Arial" fo:font-size="16pt" fo:font-weight="bold" fo:color="#0f172a"/></style:style>'
        '<style:style style:name="RSub" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:paragraph-properties fo:margin-bottom="0.25cm"/>'
        '<style:text-properties style:font-name="Arial" fo:font-size="9pt" fo:color="#64748b"/></style:style>'
        '<style:style style:name="RLogo" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:paragraph-properties fo:text-align="end"/></style:style>'
        '<style:style style:name="RInfoK" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:text-properties style:font-name="Arial" fo:font-size="9pt" fo:color="#475569"/></style:style>'
        '<style:style style:name="RInfoV" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:text-properties style:font-name="Arial" fo:font-size="9pt" fo:color="#0f172a"/></style:style>'
        '<style:style style:name="RHeadL" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:text-properties style:font-name="Arial" fo:font-size="8.5pt" fo:font-weight="bold" fo:color="#0f172a"/></style:style>'
        '<style:style style:name="RHeadR" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:paragraph-properties fo:text-align="end"/>'
        '<style:text-properties style:font-name="Arial" fo:font-size="8.5pt" fo:font-weight="bold" fo:color="#0f172a"/></style:style>'
        '<style:style style:name="RCellL" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:text-properties style:font-name="Arial" fo:font-size="8.3pt"/></style:style>'
        '<style:style style:name="RCellR" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:paragraph-properties fo:text-align="end"/>'
        '<style:text-properties style:font-name="Arial" fo:font-size="8.3pt"/></style:style>'
        '<style:style style:name="RSumH" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:paragraph-properties fo:margin-bottom="0.06cm"/>'
        '<style:text-properties style:font-name="Arial" fo:font-size="9.5pt" fo:font-weight="bold" fo:color="#0f172a"/></style:style>'
        '<style:style style:name="RSumK" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:text-properties style:font-name="Arial" fo:font-size="9pt" fo:color="#475569"/></style:style>'
        '<style:style style:name="RSumV" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:paragraph-properties fo:text-align="end" fo:margin-right="0.5cm"/>'
        '<style:text-properties style:font-name="Arial" fo:font-size="9pt" fo:font-weight="bold" fo:color="#0f172a"/></style:style>'
        '<style:style style:name="RSecH" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:paragraph-properties fo:margin-top="0.45cm" fo:margin-bottom="0.1cm"/>'
        '<style:text-properties style:font-name="Arial" fo:font-size="10.5pt" fo:font-weight="bold" fo:color="#0f172a"/></style:style>'
        '<style:style style:name="RGap" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:text-properties fo:font-size="6pt"/></style:style>'
        '<style:style style:name="RBody" style:family="paragraph" style:parent-style-name="Standard">'
        '<style:paragraph-properties fo:margin-top="0.15cm" fo:margin-bottom="0.15cm"/>'
        '<style:text-properties style:font-name="Arial" fo:font-size="9.5pt"/></style:style>'
        '<style:style style:name="RT" style:family="table">'
        '<style:table-properties style:width="%.2fcm" table:align="left"/></style:style>'
        '<style:style style:name="RInfo" style:family="table">'
        '<style:table-properties style:width="%.2fcm" table:align="left"/></style:style>'
        '<style:style style:name="RInfo.A" style:family="table-column">'
        '<style:table-column-properties style:column-width="3.4cm"/></style:style>'
        '<style:style style:name="RInfo.B" style:family="table-column">'
        '<style:table-column-properties style:column-width="%.2fcm"/></style:style>'
        '<style:style style:name="RHeadC" style:family="table-cell">'
        '<style:table-cell-properties fo:padding="0.09cm" fo:background-color="#e2e8f0" '
        'fo:border-bottom="1pt solid #334155" fo:border-top="none" fo:border-left="none" fo:border-right="none"/></style:style>'
        '<style:style style:name="RRowC" style:family="table-cell">'
        '<style:table-cell-properties fo:padding="0.08cm" fo:border-bottom="0.5pt solid #cbd5e1" '
        'fo:border-top="none" fo:border-left="none" fo:border-right="none"/></style:style>'
        '<style:style style:name="RPlainC" style:family="table-cell">'
        '<style:table-cell-properties fo:padding="0.03cm" fo:border="none"/></style:style>'
        % (table_width, info_w, info_w - 3.4)
        + col_styles + sum_styles + detail_styles
    )


def reference_page(title, tid, groups):
    x = [
        '<text:p text:style-name="PBreak">Verfügbare Felder – %s</text:p>' % esc(title),
        '<text:p text:style-name="PRefHint">Vorlagentyp: %d – %s</text:p>' % (tid, esc(title)),
        '<text:p text:style-name="PRefHint">Alle Felder dieser Vorlage: links der Name, rechts der Wert beim Export. '
        'Felder in eigene Vorlagen kopieren (Einfügen › Feldbefehl › Platzhalter) und diese Seite löschen.</text:p>',
    ]
    for gi, (gtitle, fields) in enumerate(groups):
        x.append('<text:p text:style-name="PRefH">%s</text:p>' % esc(gtitle))
        x.append(
            '<table:table table:name="Ref%d" table:style-name="RefT">'
            '<table:table-column table:style-name="RefT.A"/><table:table-column table:style-name="RefT.B"/>'
            % (gi + 1)
        )
        for f in fields:
            val = '' if '(' in f else ph(f)
            x.append(
                '<table:table-row>'
                + cell('RefT.C', 'PRefKey', esc('<' + f + '>'))
                + cell('RefT.C', 'PRefVal', val)
                + '</table:table-row>'
            )
        x.append('</table:table>')
    return ''.join(x)


def extract_logo_xml(base_content):
    m = re.search(r'<text:p text:style-name="JLogo">.*?</text:p>', base_content, re.S)
    assert m, 'Logo paragraph not found in base template'
    return m.group(0)


COMPANY_FIELDS = [
    'companyinfo.company', 'companyinfo.business', 'companyinfo.firstname', 'companyinfo.name',
    'companyinfo.street', 'companyinfo.zip', 'companyinfo.city', 'companyinfo.country',
    'companyinfo.phone', 'companyinfo.email', 'companyinfo.taxnumber', 'companyinfo.vatid',
    'companyinfo.bankname', 'companyinfo.account', 'companyinfo.banknumber',
]


def write_odt(tid, slug_name, title, subtitle, cols, info_rows, sum_blocks, ref_groups,
              portrait=False, detail_rows=None, description_field=None):
    files = load_base(BASE_LANDSCAPE)
    base_c = files['content.xml'].decode('utf-8')
    logo_xml = extract_logo_xml(base_c)

    table_width = 17.4 if portrait else 26.7
    extra_styles = build_styles(table_width, cols, sum_blocks, portrait=portrait)

    # Keep automatic-styles header + base PBreak/PRef* styles from demo-09.odt
    idx_auto_end = base_c.index('</office:automatic-styles>')
    c = base_c[:idx_auto_end] + extra_styles + base_c[idx_auto_end:]

    a = c.index('</text:sequence-decls>') + len('</text:sequence-decls>')
    end = c.index('</office:text>')

    body = [
        logo_xml,
        '<text:p text:style-name="RTitle">%s</text:p>' % esc(title),
        '<text:p text:style-name="RSub">%s · %s</text:p>' % (ph('companyinfo.company'), esc(subtitle)),
    ]

    if info_rows:
        body.append('<table:table table:name="Info" table:style-name="RInfo">'
                    '<table:table-column table:style-name="RInfo.A"/>'
                    '<table:table-column table:style-name="RInfo.B"/>')
        for k, v in info_rows:
            body.append('<table:table-row>' + cell('RPlainC', 'RInfoK', esc(k)) + cell('RPlainC', 'RInfoV', v) + '</table:table-row>')
        body.append('</table:table><text:p text:style-name="RGap"/>')

    if detail_rows:
        body.append('<table:table table:name="Daten1" table:style-name="DT">'
                    '<table:table-column table:style-name="DT.A"/>'
                    '<table:table-column table:style-name="DT.B"/>')
        for k, v in detail_rows:
            body.append('<table:table-row>' + cell('DT.C', 'RInfoK', esc(k)) + cell('DT.C', 'RInfoV', v) + '</table:table-row>')
        body.append('</table:table>')
        if description_field:
            body.append('<text:p text:style-name="RSecH">Beschreibung / Notizen</text:p>')
            body.append('<text:p text:style-name="RBody">%s</text:p>' % ph(description_field))
    else:
        col_defs = ''.join('<table:table-column table:style-name="RT.%d"/>' % i for i in range(len(cols)))
        body.append('<table:table table:name="Kopf" table:style-name="RT">' + col_defs + '<table:table-row>'
                    + ''.join(cell('RHeadC', 'RHeadR' if r else 'RHeadL', esc(n)) for n, _, r in cols)
                    + '</table:table-row></table:table>')
        body.append('<table:table table:name="xtable1" table:style-name="RT">' + col_defs + '<table:table-row>'
                    + ''.join(cell('RRowC', 'RCellR' if r else 'RCellL') for _, _, r in cols)
                    + '</table:table-row></table:table>')

    if sum_blocks:
        body.append('<table:table table:name="Summen" table:style-name="RSumT">'
                    + '<table:table-column table:style-name="RSumT.K"/><table:table-column table:style-name="RSumT.V"/>' * len(sum_blocks))
        body.append('<table:table-row>' + ''.join(
            cell('RPlainC', 'RSumH', esc(bt)) + cell('RPlainC', 'RSumH') for bt, _ in sum_blocks
        ) + '</table:table-row>')
        max_rows = max(len(br) for _, br in sum_blocks)
        for i in range(max_rows):
            row_xml = ''
            for _, br in sum_blocks:
                if i < len(br):
                    rk, rv = br[i]
                    row_xml += cell('RPlainC', 'RSumK', esc(rk)) + cell('RPlainC', 'RSumV', ph(rv))
                else:
                    row_xml += cell('RPlainC', 'RSumK') + cell('RPlainC', 'RSumV')
            body.append('<table:table-row>' + row_xml + '</table:table-row>')
        body.append('</table:table>')

    body.append(reference_page(title, tid, ref_groups))
    final_c = c[:a] + ''.join(body) + c[end:]
    styles_xml = set_page_layout(files['styles.xml'].decode('utf-8'), portrait=portrait)

    # Validate XML well-formedness
    xml.dom.minidom.parseString(final_c.encode('utf-8'))
    xml.dom.minidom.parseString(styles_xml.encode('utf-8'))

    def zipinfo(name):
        zi = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
        zi.create_system = 3
        return zi

    out = io.BytesIO()
    with zipfile.ZipFile(out, 'w') as zo:
        zo.writestr(zipinfo('mimetype'), files['mimetype'], compress_type=zipfile.ZIP_STORED)
        for n, d in files.items():
            if n in ('mimetype', 'Pictures/logo.png'):
                continue
            if n == 'content.xml':
                d = final_c.encode('utf-8')
            elif n == 'styles.xml':
                d = styles_xml.encode('utf-8')
            zo.writestr(zipinfo(n), d, compress_type=zipfile.ZIP_DEFLATED)
        zo.writestr(zipinfo('Pictures/logo.png'), open(LOGO_PATH, 'rb').read(), compress_type=zipfile.ZIP_STORED)

    data = out.getvalue()
    res_path = os.path.join(RES_OUT, 'demo-%02d.odt' % tid)
    dl_path = os.path.join(DL_OUT, 'Demo-%02d-%s.odt' % (tid, slug_name))
    open(res_path, 'wb').write(data)
    open(dl_path, 'wb').write(data)
    print(f'Generated demo-{tid:02d}.odt ({slug_name}): {len(data):,} bytes')


def main():
    # 18: Ausgabe (Expense detail sheet, portrait)
    write_odt(
        tid=18,
        slug_name='Ausgabe',
        title='Ausgabenbeleg',
        subtitle='Einzelbeleg (Ausgabe)',
        cols=[],
        info_rows=[
            ('Belegnummer', ph('report.number')),
            ('Datum', ph('report.date')),
            ('Erstellt am', ph('report.datenow')),
        ],
        sum_blocks=None,
        detail_rows=[
            ('Bezeichnung / Empfänger', ph('report.name')),
            ('Belegnummer', ph('report.number')),
            ('Datum', ph('report.date')),
            ('Status', ph('report.status')),
            ('Konto', ph('report.account')),
            ('Gruppe', ph('report.group')),
            ('Netto', ph('report.netvalue')),
            ('Steuer (Vorsteuer)', ph('report.taxvalue')),
            ('Steuersatz', ph('report.taxpercent')),
            ('Brutto', ph('report.grosvalue')),
        ],
        description_field='report.description',
        ref_groups=[
            ('Ausgabe', ['report.name', 'report.number', 'report.date', 'report.status', 'report.account',
                         'report.group', 'report.netvalue', 'report.taxvalue', 'report.taxpercent',
                         'report.grosvalue', 'report.description', 'report.datenow']),
            ('Firma', COMPANY_FIELDS),
        ],
        portrait=True,
    )

    # 19: Einnahme (Revenue detail sheet, portrait)
    write_odt(
        tid=19,
        slug_name='Einnahme',
        title='Einnahmenbeleg',
        subtitle='Einzelbeleg (Einnahme)',
        cols=[],
        info_rows=[
            ('Belegnummer', ph('report.number')),
            ('Datum', ph('report.date')),
            ('Erstellt am', ph('report.datenow')),
        ],
        sum_blocks=None,
        detail_rows=[
            ('Bezeichnung / Zahler', ph('report.name')),
            ('Belegnummer', ph('report.number')),
            ('Datum', ph('report.date')),
            ('Status', ph('report.status')),
            ('Konto', ph('report.account')),
            ('Gruppe', ph('report.group')),
            ('Netto', ph('report.netvalue')),
            ('Steuer (USt.)', ph('report.taxvalue')),
            ('Steuersatz', ph('report.taxpercent')),
            ('Brutto', ph('report.grosvalue')),
        ],
        description_field='report.description',
        ref_groups=[
            ('Einnahme', ['report.name', 'report.number', 'report.date', 'report.status', 'report.account',
                          'report.group', 'report.netvalue', 'report.taxvalue', 'report.taxpercent',
                          'report.grosvalue', 'report.description', 'report.datenow']),
            ('Firma', COMPANY_FIELDS),
        ],
        portrait=True,
    )

    # 25: Vorgangsliste (ReceiptLookup, landscape, 10 cols = 26.7cm)
    write_odt(
        tid=25,
        slug_name='Vorgangsliste',
        title='Vorgangsliste',
        subtitle='Gruppiert nach Kunde',
        cols=[
            ('Nr.', 2.6, False),
            ('Typ', 2.4, False),
            ('Datum', 2.1, False),
            ('Kunde', 5.6, False),
            ('Status', 2.2, False),
            ('Konto', 2.8, False),
            ('Netto', 2.3, True),
            ('Steuer', 2.1, True),
            ('Brutto', 2.4, True),
            ('Rabatt', 2.2, True),
        ],
        info_rows=[
            ('Zeitraum', ph('report.datefrom') + ' – ' + ph('report.dateto')),
            ('Filter', ph('report.filter')),
            ('Gruppe', ph('report.group')),
            ('Benutzer', ph('report.user')),
            ('Anzahl', ph('report.count')),
            ('Erstellt am', ph('report.datenow')),
        ],
        sum_blocks=[
            ('Übersicht', [('Belege', 'report.count'), ('Kunden', 'report.customers'), ('Rabatt', 'report.discountvalue')]),
            ('Summen', [('Netto', 'report.netvalue'), ('Steuer', 'report.taxvalue'), ('Brutto', 'report.grosvalue')]),
        ],
        ref_groups=[
            ('Vorgangsliste', ['report.datefrom', 'report.dateto', 'report.datenow', 'report.filter',
                               'report.group', 'report.user', 'report.count', 'report.customers',
                               'report.netvalue', 'report.taxvalue', 'report.grosvalue',
                               'report.discountvalue', 'xtable1 (Tabelle mit 10 Spalten)']),
            ('Firma', COMPANY_FIELDS),
        ],
    )

    # 26: Kontaktliste (ContactsList, landscape, 10 cols = 26.7cm)
    write_odt(
        tid=26,
        slug_name='Kontaktliste',
        title='Kontaktliste',
        subtitle='Kunden, Lieferanten & Kontakte',
        cols=[
            ('Nr.', 2.0, False),
            ('Firma', 4.0, False),
            ('Name', 3.0, False),
            ('Vorname', 2.4, False),
            ('Straße', 3.5, False),
            ('PLZ', 1.4, False),
            ('Ort', 2.6, False),
            ('E-Mail', 3.6, False),
            ('Telefon', 2.4, False),
            ('Typ', 1.8, False),
        ],
        info_rows=[
            ('Filter', ph('report.filter')),
            ('Gruppe', ph('report.group')),
            ('Anzahl', ph('report.count')),
            ('Erstellt am', ph('report.datenow')),
        ],
        sum_blocks=None,
        ref_groups=[
            ('Kontaktliste', ['report.filter', 'report.group', 'report.count', 'report.datenow',
                              'report.user', 'xtable1 (Tabelle mit 10 Spalten)']),
            ('Firma', COMPANY_FIELDS),
        ],
    )

    # 27: Artikelliste / Stückliste (ProductsOverview & ProductListsPanel, landscape, 9 cols = 26.7cm)
    write_odt(
        tid=27,
        slug_name='Artikelliste',
        title='Artikelliste',
        subtitle='Artikelübersicht & Stücklisten',
        cols=[
            ('Nr.', 2.4, False),
            ('Bezeichnung', 6.4, False),
            ('Typ', 2.3, False),
            ('Warengruppe', 3.4, False),
            ('Menge / Einheit', 2.5, False),
            ('EK netto', 2.4, True),
            ('VK netto', 2.4, True),
            ('USt. %', 1.9, True),
            ('Gesamt netto', 3.0, True),
        ],
        info_rows=[
            ('Bezeichnung', ph('report.title')),
            ('Filter / Gruppe', ph('report.group')),
            ('Positionen', ph('report.count')),
            ('Erstellt am', ph('report.datenow')),
        ],
        sum_blocks=[
            ('Summen', [('Netto', 'report.netvalue'), ('Steuer', 'report.taxvalue'), ('Brutto', 'report.grosvalue')]),
        ],
        ref_groups=[
            ('Artikelliste', ['report.title', 'report.group', 'report.count', 'report.datenow',
                              'report.netvalue', 'report.taxvalue', 'report.grosvalue',
                              'xtable1 (Tabelle mit 9 Spalten)']),
            ('Firma', COMPANY_FIELDS),
        ],
    )

    # 28: Lagerbestand (WarehousePanel stock, landscape, 7 cols = 26.7cm)
    write_odt(
        tid=28,
        slug_name='Lagerbestand',
        title='Lagerbestand',
        subtitle='Aktuelle Bestandsübersicht',
        cols=[
            ('Nr.', 2.8, False),
            ('Artikel', 8.2, False),
            ('Einheit', 2.2, False),
            ('Bestand', 3.0, True),
            ('Mindestbestand', 3.0, True),
            ('Differenz', 3.0, True),
            ('Status', 4.5, False),
        ],
        info_rows=[
            ('Lagerort / Filter', ph('report.filter')),
            ('Artikel gesamt', ph('report.count')),
            ('Unter Mindestbestand', ph('report.lowcount')),
            ('Erstellt am', ph('report.datenow')),
        ],
        sum_blocks=[
            ('Bestand', [('Artikel', 'report.count'), ('Gesamtmenge', 'report.totalqty'), ('Unter Minimum', 'report.lowcount')]),
        ],
        ref_groups=[
            ('Lagerbestand', ['report.filter', 'report.count', 'report.totalqty', 'report.lowcount',
                              'report.datenow', 'report.user', 'xtable1 (Tabelle mit 7 Spalten)']),
            ('Firma', COMPANY_FIELDS),
        ],
    )

    # 29: Lagerbuchungen (WarehousePanel moves, landscape, 9 cols = 26.7cm)
    write_odt(
        tid=29,
        slug_name='Lagerbuchungen',
        title='Lagerbuchungen',
        subtitle='Wareneingänge, Ausgänge & Korrekturen',
        cols=[
            ('Datum', 2.2, False),
            ('Art', 2.4, False),
            ('Nr.', 2.2, False),
            ('Artikel', 5.2, False),
            ('Lagerort', 2.8, False),
            ('Menge', 2.1, True),
            ('Benutzer', 2.6, False),
            ('Beleg', 2.8, False),
            ('Notiz', 4.4, False),
        ],
        info_rows=[
            ('Lagerort / Filter', ph('report.filter')),
            ('Zeitraum', ph('report.datefrom') + ' – ' + ph('report.dateto')),
            ('Buchungen', ph('report.count')),
            ('Erstellt am', ph('report.datenow')),
        ],
        sum_blocks=[
            ('Übersicht', [('Buchungen', 'report.count'), ('Menge gesamt', 'report.totalqty')]),
        ],
        ref_groups=[
            ('Lagerbuchungen', ['report.filter', 'report.datefrom', 'report.dateto', 'report.count',
                                'report.totalqty', 'report.datenow', 'report.user',
                                'xtable1 (Tabelle mit 9 Spalten)']),
            ('Firma', COMPANY_FIELDS),
        ],
    )

    # 30: Verkaufsstatistik (SalesStatisticsPanel, landscape, 9 cols = 26.7cm)
    write_odt(
        tid=30,
        slug_name='Verkaufsstatistik',
        title='Verkaufsstatistik',
        subtitle='Verkäufe im Vergleich zu Lagerbuchungen',
        cols=[
            ('Nr.', 2.5, False),
            ('Artikel', 6.4, False),
            ('Einheit', 2.0, False),
            ('Verkauft', 2.3, True),
            ('Ausgebucht', 2.5, True),
            ('Differenz', 2.3, True),
            ('Belege', 1.8, True),
            ('Umsatz netto', 3.0, True),
            ('Status', 3.9, False),
        ],
        info_rows=[
            ('Zeitraum', ph('report.datefrom') + ' – ' + ph('report.dateto')),
            ('Lager / Filter', ph('report.filter')),
            ('Artikel gesamt', ph('report.count')),
            ('Erstellt am', ph('report.datenow')),
        ],
        sum_blocks=[
            ('Verkäufe', [('Umsatz netto', 'report.netvalue'), ('Artikel verkauft', 'report.count'), ('Belege', 'report.documents')]),
            ('Prüfung', [('Abweichungen', 'report.issues')]),
        ],
        ref_groups=[
            ('Verkaufsstatistik', ['report.datefrom', 'report.dateto', 'report.filter', 'report.count',
                                   'report.netvalue', 'report.documents', 'report.issues',
                                   'report.datenow', 'report.user', 'xtable1 (Tabelle mit 9 Spalten)']),
            ('Firma', COMPANY_FIELDS),
        ],
    )


    # 31: Verlauf (HistoryPanel, landscape, 9 cols = 26.7cm)
    write_odt(
        tid=31,
        slug_name='Verlauf',
        title='Verlauf',
        subtitle='Aktivitäts- und Änderungsprotokoll',
        cols=[
            ('Datum', 2.4, False),
            ('Art', 1.4, False),
            ('Nr.', 1.6, False),
            ('Eintrag', 4.4, False),
            ('Gruppe', 2.6, False),
            ('Anzahl', 1.6, True),
            ('Benutzer', 2.6, False),
            ('Kontext', 2.8, False),
            ('Details', 7.3, False),
        ],
        info_rows=[
            ('Filter', ph('report.filter')),
            ('Zeitraum', ph('report.datefrom') + ' – ' + ph('report.dateto')),
            ('Einträge', ph('report.count')),
            ('Erstellt am', ph('report.datenow')),
        ],
        sum_blocks=None,
        ref_groups=[
            ('Verlauf', ['report.filter', 'report.datefrom', 'report.dateto', 'report.count',
                         'report.datenow', 'report.user', 'xtable1 (Tabelle mit 9 Spalten)']),
            ('Firma', COMPANY_FIELDS),
        ],
    )


if __name__ == '__main__':
    main()
