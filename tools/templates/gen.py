import re, os, sys, zipfile, shutil, io, zlib
REPO = sys.argv[1]
OUT = os.path.join(REPO, 'src/main/resources/extra/templates')
os.makedirs(OUT, exist_ok=True)

# ---- columns of the tables (base structure + Derby updates)
inst = open(os.path.join(REPO, 'src/main/java/mpv5/db/common/DatabaseInstallation.java'), encoding='utf-8').read()
upd = open(os.path.join(REPO, 'src/main/java/mpv5/db/common/DatabaseUpdater.java'), encoding='utf-8').read()
a = inst.index('DERBY_STRUCTURE'); inst = inst[a:inst.index('};', a)]
a = upd.index('UPDATES_DERBY'); upd = upd[a:upd.index('mysql updates')]
cols = {}
def add_create(text):
    text = re.sub(r'"\s*\+\s*"', '', text)
    for m in re.finditer(r'CREATE TABLE (\w+)\s*\((.*?)\)"\s*(?:\+|,|\})', text, re.S):
        body = m.group(2)
        body = re.sub(r'"\s*\+\s*"', '', body)
        depth = 0; parts = []; cur = ''
        for ch in body:
            if ch == '(':
                depth += 1
            elif ch == ')':
                depth -= 1
            if ch == ',' and depth == 0:
                parts.append(cur); cur = ''
            else:
                cur += ch
        parts.append(cur)
        names = []
        for p in parts:
            w = p.strip().split()
            if not w:
                continue
            if w[0].upper() in ('PRIMARY', 'CONSTRAINT', 'FOREIGN', 'UNIQUE', 'CHECK', 'KEY', 'INDEX'):
                continue
            names.append(w[0].lower())
        cols.setdefault(m.group(1).lower(), [])
        for n in names:
            if n not in cols[m.group(1).lower()]:
                cols[m.group(1).lower()].append(n)
add_create(inst); add_create(upd)
for m in re.finditer(r'ALTER TABLE (\w+) ADD (?:COLUMN )?(\w+)', upd, re.I):
    t, c = m.group(1).lower(), m.group(2).lower()
    cols.setdefault(t, [])
    if c not in cols[t]:
        cols[t].append(c)
SKIP = {'ids', 'intaddedby', 'reserve1', 'reserve2', 'password', 'invisible', 'hierarchypath', 'defaults', 'data'}
def fields(table, prefix):
    return [prefix + c for c in cols.get(table, []) if c not in SKIP]

# formatted helpers known from the bundled template / docs
ITEM_EXTRA = ['item.servicedate', 'item.netvaluef', 'item.taxvaluef', 'item.grosvaluef', 'item.discountvaluef', 'item.discountnetdifferencef',
              'item.contact.fullname', 'item.contact.invoiceaddress.company', 'item.contact.invoiceaddress.title',
              'item.contact.invoiceaddress.fullname', 'item.contact.invoiceaddress.street', 'item.contact.invoiceaddress.zip',
              'item.contact.invoiceaddress.city', 'item.contact.invoiceaddress.country',
              'item.contact.deliveryaddress.company', 'item.contact.deliveryaddress.title', 'item.contact.deliveryaddress.fullname',
              'item.contact.deliveryaddress.cname', 'item.contact.deliveryaddress.street',
              'item.contact.deliveryaddress.zip', 'item.contact.deliveryaddress.city', 'item.contact.deliveryaddress.country',
              'item.paymentiban', 'item.paymentbic', 'item.paymentbank', 'item.paymentaccountname', 'item.paymentaccountholder', 'item.paymentdays',
              'item.paymentduedate', 'item.paymentterms', 'item.skontopercent', 'item.skontodays', 'item.skontodate',
              'item.skontoamount', 'item.skontopayamount', 'group', 'addedby', 'addedbyfull',
              'item.vatgroupcount', 'item.hasmultipletaxrates', 'item.vatgroup1.rate', 'item.vatgroup1.ratevalue',
              'item.vatgroup1.name', 'item.vatgroup1.netf', 'item.vatgroup1.vatf', 'item.vatgroup1.grossf',
              'item.vatgroup1.category', 'item.vatgroup1.note', 'item.taxnotes',
              'item.correctedinvoice', 'item.correctedinvoicenumber', 'item.correctedinvoicedate',
              'item.currency', 'item.incoterms', 'item.netweight', 'item.grossweight', 'item.packages']
COMPANY = ['companyinfo.' + k for k in ['company', 'business', 'firstname', 'name', 'street', 'zip', 'city', 'country', 'phoneprefix', 'phone',
           'fax', 'email', 'account', 'banknumber', 'bankname', 'bankowner', 'account1', 'taxnumber', 'taxauthority', 'taxmandant',
           'taxadvsior', 'taxadvjob', 'payterm', 'sepacreditorid', 'vatid', 'eori', 'peppolid']]

# ---- the base template
z = zipfile.ZipFile(os.path.join(REPO, 'src/main/resources/extra/DE-Yabs-2.0.odt'))
files = {n: z.read(n) for n in z.namelist()}
content = files['content.xml'].decode('utf-8')
manifest = files['META-INF/manifest.xml'].decode('utf-8')
# room for the QR code on the first page: with the fonts of Linux (Liberation) the empty paragraph after
# the QR code and the empty spacer before the payment term pushed a 5-position invoice onto an empty
# second page with only the footer (YabsQRCodeGeneratorTest). The tax note before the payment term
# keeps the gap to the VAT table.
EMPTY_AFTER_QR = '</draw:frame></text:p><text:p text:style-name="P9"><text:span text:style-name="T6"/></text:p>'
assert content.count(EMPTY_AFTER_QR) == 1
content = content.replace(EMPTY_AFTER_QR, '</draw:frame></text:p>')
SPACER_BEFORE_TERM = ('<text:p text:style-name="P9"/><text:p text:style-name="P9"><text:span text:style-name="T6">'
                      '<text:placeholder text:placeholder-type="text">&lt;item.contact.zahlungsziel&gt;')
assert content.count(SPACER_BEFORE_TERM) == 1, content.count(SPACER_BEFORE_TERM)
content = content.replace(SPACER_BEFORE_TERM, SPACER_BEFORE_TERM[len('<text:p text:style-name="P9"/>'):])
# the address window: a company or club is the addressee (UStG § 14: the name of the recipient), the
# person below it. All lines from the invoice address of the contact (an additional address of the type
# invoice or both; without one the main data of the contact): line 1 the company (empty for private
# persons), line 2 the title with the name of the person, then street, postcode/city, country. Same
# number of lines as before (title / name). The delivery note takes the delivery address (make()).
ADDRESS_NAME = ('<text:p text:style-name="P11"><text:placeholder text:placeholder-type="text">&lt;item.contact.title&gt;</text:placeholder></text:p>'
                '<text:p text:style-name="P11"><text:placeholder text:placeholder-type="text">&lt;item.contact.fullname&gt;</text:placeholder></text:p>')
assert content.count(ADDRESS_NAME) == 1
content = content.replace(ADDRESS_NAME,
                          '<text:p text:style-name="P11"><text:placeholder text:placeholder-type="text">&lt;item.contact.invoiceaddress.company&gt;</text:placeholder></text:p>'
                          '<text:p text:style-name="P11"><text:placeholder text:placeholder-type="text">&lt;item.contact.invoiceaddress.title&gt;</text:placeholder> '
                          '<text:placeholder text:placeholder-type="text">&lt;item.contact.invoiceaddress.fullname&gt;</text:placeholder></text:p>')
ADDRESS_BLOCK = re.compile(r'&lt;item\.contact\.invoiceaddress\.company&gt;.*?&lt;item\.contact\.invoiceaddress\.country&gt;', re.S)
assert len(ADDRESS_BLOCK.findall(content)) == 1
def delivery_address(c):
    # the delivery note goes to the delivery address
    return ADDRESS_BLOCK.sub(lambda m: m.group(0).replace('.invoiceaddress.', '.deliveryaddress.'), c, 1)

ph = lambda n: '<text:placeholder text:placeholder-type="text">&lt;%s&gt;</text:placeholder>' % n
def esc(s): return s.replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;')

STYLES = ('<style:style style:name="PBreak" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:break-before="page"/>'
          '<style:text-properties fo:font-size="13pt" fo:font-weight="bold"/></style:style>'
          '<style:style style:name="PRefHint" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties fo:font-size="8pt" fo:color="#666666"/></style:style>'
          '<style:style style:name="PRefKey" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties style:font-name="Courier New" fo:font-size="7.5pt" fo:color="#444444"/></style:style>'
          '<style:style style:name="PRefVal" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties fo:font-size="8pt"/></style:style>'
          '<style:style style:name="RefT" style:family="table"><style:table-properties style:width="17cm" table:align="left"/></style:style>'
          '<style:style style:name="RefT.A" style:family="table-column"><style:table-column-properties style:column-width="7cm"/></style:style>'
          '<style:style style:name="RefT.B" style:family="table-column"><style:table-column-properties style:column-width="10cm"/></style:style>'
          '<style:style style:name="RefT.C" style:family="table-cell"><style:table-cell-properties fo:padding="0.04cm" fo:border-bottom="0.5pt solid #dddddd" fo:border-top="none" fo:border-left="none" fo:border-right="none"/></style:style>'
          '<style:style style:name="frLogo" style:family="graphic" style:parent-style-name="Graphics"><style:graphic-properties style:vertical-pos="top" style:vertical-rel="baseline" fo:padding="0cm" fo:border="none"/></style:style>')
BARCODE_STYLES = ('<style:style style:name="frBarcode" style:family="graphic" style:parent-style-name="Graphics"><style:graphic-properties style:vertical-pos="top" style:vertical-rel="baseline" fo:padding="0cm" fo:border="none"/></style:style>'
                  '<style:style style:name="HeadT" style:family="table"><style:table-properties style:width="16.14cm" table:align="left"/></style:style>'
                  '<style:style style:name="HeadT.A" style:family="table-column"><style:table-column-properties style:column-width="10.94cm"/></style:style>'
                  '<style:style style:name="HeadT.B" style:family="table-column"><style:table-column-properties style:column-width="5.2cm"/></style:style>'
                  '<style:style style:name="HeadT.C" style:family="table-cell"><style:table-cell-properties style:vertical-align="middle" fo:padding="0cm" fo:border="none"/></style:style>'
                  '<style:style style:name="PBarcode" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:text-align="end"/></style:style>')

def reference(title, groups, tid=None, tname=None, has_barcode=True):
    x = ['<text:p text:style-name="PBreak">%s</text:p>' % esc(title)]
    if tid is not None:
        # the template type, for easier debugging: which kind of document uses this template
        x.append('<text:p text:style-name="PRefHint">%s</text:p>' % esc('Vorlagentyp: %d – %s' % (tid, tname)))
    x += ['<text:p text:style-name="PRefHint">%s</text:p>' % esc('Alle Felder dieser Vorlage: links der Name, rechts der Wert beim Export. Felder in eigene Vorlagen kopieren (Einfügen › Feldbefehl › Platzhalter) und diese Seite löschen.')]
    if has_barcode:
        x.append('<text:p text:style-name="PRefHint">%s</text:p>' % esc('Bildfelder (Name der Grafik in den Bildeigenschaften): Barcode.img oder Code39.img (Code-39-Barcode der Dokumentnummer cnumber), QRCode.img (EPC-Zahlungs-QR-Code bei Rechnungen).'))
    for gname, flist in groups:
        if not flist:
            continue
        x.append('<text:p text:style-name="P5"><text:span text:style-name="T6">%s</text:span></text:p>' % esc(gname))
        x.append('<table:table table:name="Felder_%d" table:style-name="RefT"><table:table-column table:style-name="RefT.A"/><table:table-column table:style-name="RefT.B"/>' % (zlib.crc32(gname.encode("utf-8")) % 100000))
        for f in flist:
            x.append('<table:table-row><table:table-cell table:style-name="RefT.C" office:value-type="string"><text:p text:style-name="PRefKey">%s</text:p></table:table-cell>'
                     '<table:table-cell table:style-name="RefT.C" office:value-type="string"><text:p text:style-name="PRefVal">%s</text:p></table:table-cell></table:table-row>' % (esc(f), ph(f)))
        x.append('</table:table>')
    return ''.join(x)

# ---- the VAT per rate (§ 14 Abs. 4 Nr. 8 UStG): a column with the rate of each position, and below the
# totals one row per VAT rate (the row with <vatgroups.*> is repeated for each rate) and the sum
VAT_STYLES = ('<style:style style:name="Tabelle1.F" style:family="table-column"><style:table-column-properties style:column-width="1.4cm" style:rel-column-width="794*"/></style:style>'
              '<style:style style:name="xtable1.F" style:family="table-column"><style:table-column-properties style:column-width="1.4cm"/></style:style>'
              '<style:style style:name="VatT" style:family="table"><style:table-properties style:width="10.5cm" fo:margin-top="0.3cm" table:align="right"/></style:style>'
              '<style:style style:name="VatT.A" style:family="table-column"><style:table-column-properties style:column-width="3cm"/></style:style>'
              '<style:style style:name="VatT.B" style:family="table-column"><style:table-column-properties style:column-width="2.5cm"/></style:style>'
              '<style:style style:name="VatT.H" style:family="table-cell"><style:table-cell-properties fo:padding="0.05cm" fo:border-left="none" fo:border-right="none" fo:border-top="none" fo:border-bottom="0.002cm solid #000000"/></style:style>'
              '<style:style style:name="VatT.C" style:family="table-cell"><style:table-cell-properties fo:padding="0.05cm" fo:border="none"/></style:style>'
              '<style:style style:name="VatT.S" style:family="table-cell"><style:table-cell-properties fo:padding="0.05cm" fo:border-left="none" fo:border-right="none" fo:border-bottom="none" fo:border-top="0.002cm solid #000000"/></style:style>'
              '<style:style style:name="VatP" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:text-align="end"/><style:text-properties fo:font-size="9pt"/></style:style>'
              '<style:style style:name="VatPL" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties fo:font-size="9pt"/></style:style>'
              '<style:style style:name="VatPB" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:text-align="end"/><style:text-properties fo:font-size="9pt" fo:font-weight="bold"/></style:style>'
              '<style:style style:name="VatPBL" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties fo:font-size="9pt" fo:font-weight="bold"/></style:style>'
              '<style:style style:name="TaxNote" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:margin-top="0.3cm"/><style:text-properties fo:font-size="9pt" fo:font-weight="bold"/></style:style>')

def vat_layout(c):
    """the tax rate column in the positions (format 1,2,4,5,7,6) and the VAT table after the totals"""
    # the text column gives 1.4 cm to the rate column
    for old, new in (('<style:table-column-properties style:column-width="8.49cm" style:rel-column-width="4813*"/>',
                      '<style:table-column-properties style:column-width="7.09cm" style:rel-column-width="4019*"/>'),
                     ('<style:table-column-properties style:column-width="8.467cm"/>',
                      '<style:table-column-properties style:column-width="7.067cm"/>')):
        assert c.count(old) == 1, old
        c = c.replace(old, new)
    c = c.replace('</office:automatic-styles>', VAT_STYLES + '</office:automatic-styles>', 1)
    # header: "USt." before "Gesamt"
    old = '<table:table-column table:style-name="Tabelle1.D"/><table:table-column table:style-name="Tabelle1.E"/>'
    assert c.count(old) == 1
    c = c.replace(old, '<table:table-column table:style-name="Tabelle1.D"/><table:table-column table:style-name="Tabelle1.F"/><table:table-column table:style-name="Tabelle1.E"/>')
    old = '<table:table-cell table:style-name="Tabelle1.A1" office:value-type="string"><text:p text:style-name="P21">Gesamt</text:p></table:table-cell>'
    assert c.count(old) == 1
    c = c.replace(old, '<table:table-cell table:style-name="Tabelle1.A1" office:value-type="string"><text:p text:style-name="P21">USt.</text:p></table:table-cell>' + old)
    # the positions: one more cell before the last one of each row
    a = c.index('<table:table table:name="xtable1"')
    b = c.index('</table:table>', a)
    t = c[a:b]
    old = '<table:table-column table:style-name="xtable1.D"/><table:table-column table:style-name="xtable1.E"/>'
    assert t.count(old) == 1
    t = t.replace(old, '<table:table-column table:style-name="xtable1.D"/><table:table-column table:style-name="xtable1.F"/><table:table-column table:style-name="xtable1.E"/>')
    cell = '<table:table-cell table:style-name="xtable1.A1" office:value-type="string"><text:p text:style-name="P20"/></table:table-cell>'
    t = t.replace(cell + '</table:table-row>', cell + cell + '</table:table-row>')
    assert t.count(cell) == 6
    c = c[:a] + t + c[b:]
    # the VAT table after the totals
    def vcell(text, p='VatP', st='VatT.C'):
        return '<table:table-cell table:style-name="%s" office:value-type="string"><text:p text:style-name="%s">%s</text:p></table:table-cell>' % (st, p, text)
    vat = ('<table:table table:name="MwSt" table:style-name="VatT"><table:table-column table:style-name="VatT.A"/>'
           '<table:table-column table:style-name="VatT.B" table:number-columns-repeated="3"/>'
           '<table:table-row>' + vcell('Steuersatz', 'VatPBL', 'VatT.H') + vcell('Netto', 'VatPB', 'VatT.H') + vcell('MwSt.', 'VatPB', 'VatT.H') + vcell('Brutto', 'VatPB', 'VatT.H') + '</table:table-row>'
           '<table:table-row>' + vcell(ph('vatgroups.name'), 'VatPL') + vcell(ph('vatgroups.netf')) + vcell(ph('vatgroups.vatf')) + vcell(ph('vatgroups.grossf')) + '</table:table-row>'
           '<table:table-row>' + vcell('Gesamt', 'VatPBL', 'VatT.S') + vcell(ph('item.netvaluef'), 'VatPB', 'VatT.S') + vcell(ph('item.taxvaluef'), 'VatPB', 'VatT.S') + vcell(ph('item.grosvaluef'), 'VatPB', 'VatT.S') + '</table:table-row>'
           '</table:table>')
    # the notes the VAT categories of the positions need (reverse charge, intra-community supply, export,
    # exemption: item.taxnotes, empty for positions with VAT), #209
    vat += '<text:p text:style-name="TaxNote">%s</text:p>' % ph('item.taxnotes')
    m = TOTALS.search(c)
    assert m
    c = c[:m.end()] + vat + c[m.end():]
    return c

# ---- the tax number is the Steuernummer ("St.-Nr."), the VAT ID (USt-IdNr., companyinfo.vatid) in the empty row
# below it: invoices with reverse charge or intra-community supplies need it (§ 14a UStG), #209
TAXNO_ROW = ('<table:table-row><table:covered-table-cell/><table:table-cell table:style-name="Tabelle2.A1" office:value-type="string"><text:p text:style-name="P17">Ust-Nr:</text:p></table:table-cell>'
             '<table:table-cell table:style-name="Tabelle2.A1" office:value-type="string"><text:p text:style-name="P11">' + ph('companyinfo.taxnumber') + '</text:p></table:table-cell></table:table-row>')
EMPTY_ROW = ('<table:table-row><table:covered-table-cell/><table:table-cell table:style-name="Tabelle2.A1" office:value-type="string"><text:p text:style-name="P9"/></table:table-cell>'
             '<table:table-cell table:style-name="Tabelle2.A1" office:value-type="string"><text:p text:style-name="P17"/></table:table-cell></table:table-row>')

CUSTNO_ROW = ('<table:table-row table:style-name="Tabelle4.1"><table:table-cell table:style-name="Tabelle4.A1" office:value-type="string"><text:p text:style-name="P4">Kundennummer: </text:p></table:table-cell>'
              '<table:table-cell table:style-name="Tabelle4.B1" office:value-type="string"><text:p text:style-name="P3">' + ph('item.contact.cnumber') + '</text:p></table:table-cell></table:table-row>')

def vat_id(c):
    assert c.count(EMPTY_ROW + TAXNO_ROW + EMPTY_ROW) == 1, 'tax number row'
    vatid = ('<table:table-row><table:covered-table-cell/><table:table-cell table:style-name="Tabelle2.A1" office:value-type="string"><text:p text:style-name="P17">USt-IdNr.:</text:p></table:table-cell>'
             '<table:table-cell table:style-name="Tabelle2.A1" office:value-type="string"><text:p text:style-name="P11">' + ph('companyinfo.vatid') + '</text:p></table:table-cell></table:table-row>')
    comp_eori = ('<table:table-row><table:covered-table-cell/><table:table-cell table:style-name="Tabelle2.A1" office:value-type="string"><text:p text:style-name="P17">EORI:</text:p></table:table-cell>'
                 '<table:table-cell table:style-name="Tabelle2.A1" office:value-type="string"><text:p text:style-name="P11">' + ph('companyinfo.eori') + '</text:p></table:table-cell></table:table-row>')
    c = c.replace(EMPTY_ROW + TAXNO_ROW + EMPTY_ROW, TAXNO_ROW.replace('>Ust-Nr:<', '>St.-Nr.:<') + vatid + comp_eori, 1)
    assert c.count(CUSTNO_ROW) == 1, 'customer number row'
    cust_vat_eori = ('<table:table-row table:style-name="Tabelle4.1"><table:table-cell table:style-name="Tabelle4.A1" office:value-type="string"><text:p text:style-name="P4">USt-IdNr. / EORI: </text:p></table:table-cell>'
                     '<table:table-cell table:style-name="Tabelle4.B1" office:value-type="string"><text:p text:style-name="P3">' + ph('item.contact.taxnumber') + ' ' + ph('item.contact.eori') + '</text:p></table:table-cell></table:table-row>')
    c = c.replace(CUSTNO_ROW + '</table:table><text:p text:style-name="P3"/>', CUSTNO_ROW + cust_vat_eori + '</table:table>', 1)
    return c

# ---- the invoice of a small business (Kleinunternehmer, § 19 UStG): no VAT column, no VAT
# table, no VAT row in the totals, the note of the exemption below the totals (companyinfo.smallbusinessnote:
# the § 19 wording, or the note of the company info). Positions: format 1,2,4,5,6
KU_STYLES = ('<style:style style:name="KuNote" style:family="paragraph" style:parent-style-name="Standard">'
             '<style:paragraph-properties fo:margin-top="0.4cm" fo:margin-bottom="0.2cm"/>'
             '<style:text-properties style:font-name="Arial" fo:font-size="10pt" fo:font-weight="bold"/></style:style>')

def small_business(c):
    for old, new in (('<text:p text:style-name="P16">Netto-Einzel-Preis</text:p>', '<text:p text:style-name="P16">Einzelpreis</text:p>'),):
        assert c.count(old) == 1, old
        c = c.replace(old, new)
    c = c.replace('</office:automatic-styles>', KU_STYLES + '</office:automatic-styles>', 1)
    m = TOTALS.search(c)
    assert m
    t = m.group(0)
    rows = re.findall(r'<table:table-row>.*?</table:table-row>', t)
    assert len(rows) == 5 and 'Nettogesamtbetrag' in rows[0] and 'MwSt' in rows[3] and 'grosvaluef' in rows[4], rows
    # sum, discount, invoice amount (no VAT: gross = net)
    keep = [rows[0].replace('>Nettogesamtbetrag <', '>Summe<'), rows[1].replace('>Rabatt Netto (<', '>Rabatt (<'), rows[4]]
    assert '>Summe<' in keep[0] and '>Rabatt (<' in keep[1]
    t = t[:t.index('<table:table-row>')] + ''.join(keep) + '</table:table>'
    note = '<text:p text:style-name="KuNote">%s</text:p>' % ph('companyinfo.smallbusinessnote')
    return c[:m.start()] + t + note + c[m.end():]

# ---- the service date (Leistungsdatum, § 14 Abs. 4 Nr. 6 UStG) below the date of invoices: item.servicedate
# (the service date of the invoice, the invoice date if it has none)
DATE_ROW = re.compile(r'<table:table-row><table:covered-table-cell/><table:table-cell table:style-name="Tabelle2.A1" office:value-type="string"><text:p text:style-name="P9">Datum</text:p></table:table-cell>.*?</table:table-row>')

def service_date(c):
    m = DATE_ROW.search(c)
    assert m and '&lt;item.dateadded&gt;' in m.group(0), 'date row'
    row = m.group(0).replace('>Datum<', '>Leistungsdatum<', 1).replace('&lt;item.dateadded&gt;', '&lt;item.servicedate&gt;', 1)
    c = c[:m.end()] + row + c[m.end():]
    # the first column of the table is one cell over all rows: one row more
    t = c.index('<table:table table:name="Tabelle2"')
    span = re.compile(r'table:number-rows-spanned="(\d+)"')
    sm = span.search(c, t)
    assert sm and sm.start() < c.index('</table:table>', t)
    c = c[:sm.start()] + 'table:number-rows-spanned="%d"' % (int(sm.group(1)) + 1) + c[sm.end():]
    # a label column wide enough for "Leistungsdatum", from the empty first column (same width of the table)
    for old, new in (('<style:style style:name="Tabelle2.B" style:family="table-column"><style:table-column-properties style:column-width="1.323cm"/>',
                      '<style:style style:name="Tabelle2.B" style:family="table-column"><style:table-column-properties style:column-width="2.7cm"/>'),
                     ('<style:style style:name="Tabelle2.A" style:family="table-column"><style:table-column-properties style:column-width="10.007cm"/>',
                      '<style:style style:name="Tabelle2.A" style:family="table-column"><style:table-column-properties style:column-width="8.630cm"/>')):
        assert c.count(old) == 1, old
        c = c.replace(old, new)
    return c

# the kinds of documents which are invoices (show the service date)
INVOICE_TYPES = (0, 20, 21, 22)

# ---- a credit note corrects or cancels an invoice: "Zu Rechnung" with item.correctedinvoice ("Rechnung Nr. ...
# vom ...", empty without a reference) below the service date, the heading "Rechnungskorrektur" (in German VAT
# law a "Gutschrift" is a self-billed invoice, § 14 Abs. 2 Satz 2 UStG), #211
CREDIT_HEADING = 'Rechnungskorrektur'

def corrected_invoice(c):
    m = re.search(r'<table:table-row><table:covered-table-cell/><table:table-cell table:style-name="Tabelle2.A1" office:value-type="string"><text:p text:style-name="P9">Leistungsdatum</text:p></table:table-cell>.*?</table:table-row>', c)
    assert m, 'service date row'
    row = m.group(0).replace('>Leistungsdatum<', '>Zu Rechnung<', 1).replace('&lt;item.servicedate&gt;', '&lt;item.correctedinvoice&gt;', 1)
    assert '&lt;item.correctedinvoice&gt;' in row
    c = c[:m.end()] + row + c[m.end():]
    t = c.index('<table:table table:name="Tabelle2"')
    span = re.compile(r'table:number-rows-spanned="(\d+)"')
    sm = span.search(c, t)
    assert sm and sm.start() < c.index('</table:table>', t)
    return c[:sm.start()] + 'table:number-rows-spanned="%d"' % (int(sm.group(1)) + 1) + c[sm.end():]

# ---- compact EPC payment QR code: place it in the empty left area of the totals table (Tabelle3)
# at 2.4 cm x 2.596 cm and trim redundant blank paragraphs so invoice + VAT table + payment terms + QR stay on page 1
QR_STYLE = ('<style:style style:name="Tabelle3.QR" style:family="table-cell">'
            '<style:table-cell-properties style:vertical-align="top" fo:padding-left="0cm" fo:padding-right="0cm" '
            'fo:padding-top="0.1cm" fo:padding-bottom="0cm" fo:border-left="none" fo:border-right="none" '
            'fo:border-top="0.002cm solid #000000" fo:border-bottom="none"/></style:style>')
QR_PARA = re.compile(r'<text:p text:style-name="P9">(<draw:frame[^>]*draw:name="QRCode\.img"[^>]*>.*?</draw:frame>)</text:p>')

def compact_qr(c):
    m_qr = QR_PARA.search(c)
    assert m_qr, 'QRCode.img frame'
    frame = re.sub(r'svg:width="[^"]*"', 'svg:width="2.4cm"', m_qr.group(1), count=1)
    frame = re.sub(r'svg:height="[^"]*"', 'svg:height="2.596cm"', frame, count=1)
    c = c[:m_qr.start()] + c[m_qr.end():]
    c = c.replace('</office:automatic-styles>', QR_STYLE + '</office:automatic-styles>', 1)
    # trim excess blank lines above the heading (address window is above these in Tabelle2) and between tables
    c = c.replace('<text:p text:style-name="P5"><text:span text:style-name="T6"/></text:p>' * 3,
                  '<text:p text:style-name="P5"><text:span text:style-name="T6"/></text:p>', 1)
    c = c.replace('</table:table><text:p text:style-name="P9"/><text:p text:style-name="P9"/><table:table table:name="Tabelle3"',
                  '</table:table><text:p text:style-name="P9"/><table:table table:name="Tabelle3"', 1)
    m = TOTALS.search(c)
    assert m, 'Tabelle3'
    t = m.group(0)
    rows = re.findall(r'<table:table-row>.*?</table:table-row>', t)
    assert len(rows) >= 3, rows
    empty_a1 = '<table:table-cell table:style-name="Tabelle3.A1" office:value-type="string"><text:p text:style-name="P7"/></table:table-cell>'
    empty_a2 = '<table:table-cell table:style-name="Tabelle3.A2" office:value-type="string"><text:p text:style-name="P7"/></table:table-cell>'
    qr_cell = ('<table:table-cell table:style-name="Tabelle3.QR" table:number-columns-spanned="2" '
               'table:number-rows-spanned="%d" office:value-type="string">'
               '<text:p text:style-name="P7">%s</text:p></table:table-cell><table:covered-table-cell/>') % (len(rows), frame)
    assert rows[0].startswith('<table:table-row>' + empty_a1 + empty_a1), rows[0]
    new_rows = [rows[0].replace(empty_a1 + empty_a1, qr_cell, 1)]
    for r in rows[1:]:
        assert r.startswith('<table:table-row>' + empty_a2 + empty_a2), r
        new_rows.append(r.replace(empty_a2 + empty_a2, '<table:covered-table-cell/><table:covered-table-cell/>', 1))
    t = t[:t.index('<table:table-row>')] + ''.join(new_rows) + '</table:table>'
    return c[:m.start()] + t + c[m.end():]

LOGO = ('<text:p text:style-name="P23"><draw:frame draw:style-name="frLogo" draw:name="Logo" text:anchor-type="as-char" svg:width="4.2cm" svg:height="1.4cm" draw:z-index="3">'
        '<draw:image xlink:href="Pictures/logo.png" xlink:type="simple" xlink:show="embed" xlink:actuate="onLoad"/></draw:frame></text:p>')
BARCODE = ('<text:p text:style-name="PBarcode"><draw:frame draw:style-name="frBarcode" draw:name="Barcode.img" text:anchor-type="as-char" svg:width="5.0cm" svg:height="1.0cm" draw:z-index="4">'
           '<draw:image xlink:href="Pictures/barcode.png" xlink:type="simple" xlink:show="embed" xlink:actuate="onLoad"/></draw:frame></text:p>')
HEADING_PARA = re.compile(
    r'<text:p text:style-name="P5"><text:span text:style-name="T6">[^<]+</text:span>'
    r'<text:span text:style-name="T6"><text:placeholder text:placeholder-type="text">&lt;[^&]+&gt;</text:placeholder></text:span></text:p>')

# ---- the journal: landscape, the journal table (xtable1, columns from the template
# format: date, number, type, name, account, status, net, tax, gross, profit) and the totals
JOURNAL_FORMAT = '6,9,10,1,8,11,12,13,14,15'  # used by FirstStartSetup (columns of the journal row without the first)
JOURNAL_COLS = [('Datum', 2.3, False), ('Nummer', 2.3, False), ('Typ', 2.6, False), ('Name', 4.8, False),
                ('Konto', 3.2, False), ('Status', 2.3, False), ('Netto', 2.3, True), ('Steuer', 2.2, True),
                ('Brutto', 2.3, True), ('Gewinn', 2.4, True)]
JOURNAL_FIELDS = ['journal.datefrom', 'journal.dateto', 'journal.datenow', 'journal.group', 'journal.childgroups',
                  'journal.user', 'journal.accounts', 'journal.netvalue', 'journal.taxvalue', 'journal.grosvalue',
                  'journal.revenuevalue', 'journal.revenuetax', 'journal.revenuegrosvalue', 'journal.expensevalue',
                  'journal.expensetax', 'journal.expensegrosvalue', 'journal.profitvalue', 'journal.profittax',
                  'journal.discountvalue', 'Journal.xtable1 (Tabelle mit dem Namen xtable1)']
JSTYLES = ('<style:style style:name="JTitle" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:margin-top="0.2cm" fo:margin-bottom="0.2cm"/><style:text-properties style:font-name="Arial" fo:font-size="16pt" fo:font-weight="bold"/></style:style>'
           '<style:style style:name="JLogo" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:text-align="end"/></style:style>'
           '<style:style style:name="JInfoK" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties style:font-name="Arial" fo:font-size="9pt" fo:color="#555555"/></style:style>'
           '<style:style style:name="JInfoV" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties style:font-name="Arial" fo:font-size="9pt"/></style:style>'
           '<style:style style:name="JHeadL" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties style:font-name="Arial" fo:font-size="8.5pt" fo:font-weight="bold"/></style:style>'
           '<style:style style:name="JHeadR" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:text-align="end"/><style:text-properties style:font-name="Arial" fo:font-size="8.5pt" fo:font-weight="bold"/></style:style>'
           '<style:style style:name="JCellL" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties style:font-name="Arial" fo:font-size="8.5pt"/></style:style>'
           '<style:style style:name="JCellR" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:text-align="end"/><style:text-properties style:font-name="Arial" fo:font-size="8.5pt"/></style:style>'
           '<style:style style:name="JSumK" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties style:font-name="Arial" fo:font-size="9pt" fo:color="#555555"/></style:style>'
           '<style:style style:name="JSumV" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:text-align="end" fo:margin-right="1cm"/><style:text-properties style:font-name="Arial" fo:font-size="9pt" fo:font-weight="bold"/></style:style>'
           '<style:style style:name="JSumH" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties style:font-name="Arial" fo:font-size="9.5pt" fo:font-weight="bold"/></style:style>'
           '<style:style style:name="JGap" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties fo:font-size="6pt"/></style:style>'
           '<style:style style:name="JT" style:family="table"><style:table-properties style:width="26.7cm" table:align="left"/></style:style>'
           '<style:style style:name="JInfo" style:family="table"><style:table-properties style:width="14cm" table:align="left"/></style:style>'
           '<style:style style:name="JInfo.A" style:family="table-column"><style:table-column-properties style:column-width="3cm"/></style:style>'
           '<style:style style:name="JInfo.B" style:family="table-column"><style:table-column-properties style:column-width="11cm"/></style:style>'
           '<style:style style:name="JHeadC" style:family="table-cell"><style:table-cell-properties fo:padding="0.06cm" fo:background-color="#eeeeee" fo:border-bottom="0.75pt solid #555555" fo:border-top="none" fo:border-left="none" fo:border-right="none"/></style:style>'
           '<style:style style:name="JRowC" style:family="table-cell"><style:table-cell-properties fo:padding="0.06cm" fo:border-bottom="0.5pt solid #dddddd" fo:border-top="none" fo:border-left="none" fo:border-right="none"/></style:style>'
           '<style:style style:name="JPlainC" style:family="table-cell"><style:table-cell-properties fo:padding="0.03cm" fo:border="none"/></style:style>'
           '<style:style style:name="JSumT" style:family="table"><style:table-properties style:width="26.7cm" fo:margin-top="0.4cm" table:align="left"/></style:style>'
           '<style:style style:name="JSumT.K" style:family="table-column"><style:table-column-properties style:column-width="3.675cm"/></style:style>'
           '<style:style style:name="JSumT.V" style:family="table-column"><style:table-column-properties style:column-width="3cm"/></style:style>'
           + ''.join('<style:style style:name="JT.%d" style:family="table-column"><style:table-column-properties style:column-width="%.2fcm"/></style:style>' % (i, w)
                     for i, (n, w, r) in enumerate(JOURNAL_COLS)))

def journal(c):
    """the content of the journal: own body, landscape page"""
    c = c.replace('</office:automatic-styles>', JSTYLES + '</office:automatic-styles>', 1)
    a = c.index('</text:sequence-decls>') + len('</text:sequence-decls>')
    end = c.index('</office:text>')
    cell = lambda style, para, text='': '<table:table-cell table:style-name="%s" office:value-type="string"><text:p text:style-name="%s">%s</text:p></table:table-cell>' % (style, para, text)
    cols = ''.join('<table:table-column table:style-name="JT.%d"/>' % i for i in range(len(JOURNAL_COLS)))
    x = [LOGO.replace('text:style-name="P23"', 'text:style-name="JLogo"'),
         '<text:p text:style-name="JTitle">Journal</text:p>',
         '<table:table table:name="Info" table:style-name="JInfo"><table:table-column table:style-name="JInfo.A"/><table:table-column table:style-name="JInfo.B"/>']
    for k, v in [('Zeitraum', ph('journal.datefrom') + ' – ' + ph('journal.dateto')), ('Gruppe', ph('journal.group')),
                 ('Benutzer', ph('journal.user')), ('Konten', ph('journal.accounts')), ('Erstellt am', ph('journal.datenow'))]:
        x.append('<table:table-row>' + cell('JPlainC', 'JInfoK', esc(k)) + cell('JPlainC', 'JInfoV', v) + '</table:table-row>')
    x.append('</table:table><text:p text:style-name="JGap"/>')
    # the header and the data table: same columns; YaBS fills the first row of xtable1 once per journal line
    x.append('<table:table table:name="JournalKopf" table:style-name="JT">' + cols + '<table:table-row>'
             + ''.join(cell('JHeadC', 'JHeadR' if r else 'JHeadL', esc(n)) for n, w, r in JOURNAL_COLS) + '</table:table-row></table:table>')
    x.append('<table:table table:name="xtable1" table:style-name="JT">' + cols + '<table:table-row>'
             + ''.join(cell('JRowC', 'JCellR' if r else 'JCellL') for n, w, r in JOURNAL_COLS) + '</table:table-row></table:table>')
    # the totals: four blocks like in the journal panel
    blocks = [('Gesamt', [('Netto', 'journal.netvalue'), ('Steuer', 'journal.taxvalue'), ('Brutto', 'journal.grosvalue')]),
              ('Einnahmen (bezahlt)', [('Netto', 'journal.revenuevalue'), ('Steuer', 'journal.revenuetax'), ('Brutto', 'journal.revenuegrosvalue')]),
              ('Ausgaben (bezahlt)', [('Netto', 'journal.expensevalue'), ('Steuer', 'journal.expensetax'), ('Brutto', 'journal.expensegrosvalue')]),
              ('Gewinn', [('Netto', 'journal.profitvalue'), ('Steuer', 'journal.profittax'), ('Rabatt', 'journal.discountvalue')])]
    x.append('<table:table table:name="Summen" table:style-name="JSumT">' + '<table:table-column table:style-name="JSumT.K"/><table:table-column table:style-name="JSumT.V"/>' * 4)
    x.append('<table:table-row>' + ''.join(cell('JPlainC', 'JSumH', esc(b)) + cell('JPlainC', 'JSumH') for b, r in blocks) + '</table:table-row>')
    for i in range(3):
        x.append('<table:table-row>' + ''.join(cell('JPlainC', 'JSumK', esc(r[i][0])) + cell('JPlainC', 'JSumV', ph(r[i][1])) for b, r in blocks) + '</table:table-row>')
    x.append('</table:table>')
    c = c[:a] + ''.join(x) + c[end:]
    st = files['styles.xml'].decode('utf-8')
    old = re.search(r'(<style:page-layout style:name="Mpm1">\s*<style:page-layout-properties )([^>]*)>', st)
    props = re.sub(r'fo:page-width="[^"]*"', 'fo:page-width="29.7cm"', old.group(2))
    props = re.sub(r'fo:page-height="[^"]*"', 'fo:page-height="21cm"', props)
    props = props.replace('style:print-orientation="portrait"', 'style:print-orientation="landscape"')
    props = re.sub(r'fo:margin-(top|bottom|left|right)="[^"]*"', lambda m: 'fo:margin-%s="1.5cm"' % m.group(1), props)
    st = st[:old.start()] + old.group(1) + props + '>' + st[old.end():]
    return c, st

# the body of the documents without positions: a table of label/value rows and text paragraphs
BSTYLES = ('<style:style style:name="BT" style:family="table"><style:table-properties style:width="16cm" fo:margin-top="0.3cm" table:align="left"/></style:style>'
           '<style:style style:name="BT.A" style:family="table-column"><style:table-column-properties style:column-width="4.5cm"/></style:style>'
           '<style:style style:name="BT.B" style:family="table-column"><style:table-column-properties style:column-width="11.5cm"/></style:style>'
           '<style:style style:name="BT.C" style:family="table-cell"><style:table-cell-properties fo:padding="0.07cm" fo:border-bottom="0.5pt solid #dddddd" fo:border-top="none" fo:border-left="none" fo:border-right="none"/></style:style>'
           '<style:style style:name="BK" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties style:font-name="Arial" fo:font-size="10pt" fo:color="#555555"/></style:style>'
           '<style:style style:name="BV" style:family="paragraph" style:parent-style-name="Standard"><style:text-properties style:font-name="Arial" fo:font-size="10pt"/></style:style>'
           '<style:style style:name="BP" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:margin-top="0.25cm" fo:margin-bottom="0.15cm"/><style:text-properties style:font-name="Arial" fo:font-size="10pt"/></style:style>'
           '<style:style style:name="BH" style:family="paragraph" style:parent-style-name="Standard"><style:paragraph-properties fo:margin-top="0.4cm"/><style:text-properties style:font-name="Arial" fo:font-size="10.5pt" fo:font-weight="bold"/></style:style>')

def fill(text):
    """a text with fields written as {field}"""
    return re.sub(r'\{([a-z.]+)\}', lambda m: ph(m.group(1)), esc(text).replace('{', '{'))

def body(blocks):
    x = []
    n = 0
    for kind, data in blocks:
        if kind == 'p':
            x.append('<text:p text:style-name="BP">%s</text:p>' % fill(data))
        elif kind == 'h':
            x.append('<text:p text:style-name="BH">%s</text:p>' % esc(data))
        elif kind == 't':
            n += 1
            x.append('<table:table table:name="Daten%d" table:style-name="BT"><table:table-column table:style-name="BT.A"/><table:table-column table:style-name="BT.B"/>' % n)
            for k, v in data:
                x.append('<table:table-row><table:table-cell table:style-name="BT.C" office:value-type="string"><text:p text:style-name="BK">%s</text:p></table:table-cell>'
                         '<table:table-cell table:style-name="BT.C" office:value-type="string"><text:p text:style-name="BV">%s</text:p></table:table-cell></table:table-row>' % (esc(k), fill(v)))
            x.append('</table:table>')
    return ''.join(x)

SENDER = ('<text:span text:style-name="T7">Firma · Musterstrasse <text:s/>· D-66663 Musterheim</text:span>',
          '<text:span text:style-name="T7">%s · %s · %s %s</text:span>' % (ph('companyinfo.company'), ph('companyinfo.street'), ph('companyinfo.zip'), ph('companyinfo.city')))
# the company address on the right: the postcode with the city
COMPANY_CITY = '<text:p text:style-name="P27">' + ph('companyinfo.city') + '</text:p>'
def company_zip(c):
    assert COMPANY_CITY in c
    return c.replace(COMPANY_CITY, '<text:p text:style-name="P27">' + ph('companyinfo.zip') + ' ' + ph('companyinfo.city') + '</text:p>', 1)
DUPLICATE_NAME = re.compile(r'<text:p text:style-name="P12"><text:span text:style-name="T5">\(</text:span>.*?<text:span text:style-name="T5">\)</text:span></text:p>')
TOTALS = re.compile(r'<table:table table:name="Tabelle3".*?</table:table>')

def make(fname, title, kind, groups, prefix=None, cprefix=None, blocks=None, total_label=None, date_field=None, addressee=True, totals=None, tid=None):
    c = content
    styles_xml = None
    if kind == 'journal':
        c, styles_xml = journal(c)
    else:
        # the sender line from the company information; the name only once
        assert SENDER[0] in c
        c = company_zip(c.replace(SENDER[0], SENDER[1], 1))
        c, n = DUPLICATE_NAME.subn('', c, 1)
        assert n == 1
        if date_field:
            c = c.replace('&lt;item.dateadded&gt;', '&lt;%s&gt;' % date_field, 1)
        if not addressee:
            # products, services: nobody to address
            c = re.sub(r'<text:placeholder text:placeholder-type="text">&lt;item\.contact\.[a-z.]*&gt;</text:placeholder>', '', c)
            c = c.replace('<text:p text:style-name="P4">Kundennummer: </text:p>', '<text:p text:style-name="P4"/>', 1)
        if total_label:
            assert '>Rechnungsbetrag<' in c
            c = c.replace('>Rechnungsbetrag<', '>%s<' % esc(total_label), 1)
        if totals is not None:
            c = TOTALS.sub(lambda m: body(totals), c, 1)
        if kind == 'item':
            c = vat_layout(c)
        elif kind == 'smallbusiness':
            c = small_business(c)
        if kind in ('item', 'smallbusiness'):
            c = compact_qr(c)
            c = vat_id(c)
        if kind in ('item', 'smallbusiness') and tid in INVOICE_TYPES:
            c = service_date(c)
        if tid == 20:
            c = corrected_invoice(c)
        if tid == 3:
            c = delivery_address(c)
    if prefix:
        c = c.replace('&lt;item.contact.', '&lt;' + cprefix).replace('&lt;item.', '&lt;' + prefix)
    c = c.replace('</office:automatic-styles>', STYLES + BSTYLES + ('' if kind == 'journal' else BARCODE_STYLES) + '</office:automatic-styles>', 1)
    assert kind == 'journal' or '<text:p text:style-name="P23">Firmenlogo</text:p>' in c
    c = c.replace('<text:p text:style-name="P23">Firmenlogo</text:p>', LOGO, 1)
    c = c.replace('<text:span text:style-name="T6">Rechnung </text:span>', '<text:span text:style-name="T6">%s </text:span>' % esc(CREDIT_HEADING if tid == 20 else title), 1)
    if kind != 'journal':
        # place the Code 39 barcode (Barcode.img) right-aligned on the same row as the document heading,
        # and trim one blank P13 spacer above so the vertical height of page 1 stays unchanged
        c = c.replace('<text:p text:style-name="P13"/>' * 3, '<text:p text:style-name="P13"/>' * 2, 1)
        m_head = HEADING_PARA.search(c)
        assert m_head, 'heading paragraph for ' + fname
        head_table = ('<table:table table:name="BelegKopf" table:style-name="HeadT">'
                      '<table:table-column table:style-name="HeadT.A"/><table:table-column table:style-name="HeadT.B"/>'
                      '<table:table-row>'
                      '<table:table-cell table:style-name="HeadT.C" office:value-type="string">' + m_head.group(0) + '</table:table-cell>'
                      '<table:table-cell table:style-name="HeadT.C" office:value-type="string">' + BARCODE + '</table:table-cell>'
                      '</table:table-row></table:table>')
        c = c[:m_head.start()] + head_table + c[m_head.end():]
    end = c.index('</office:text>')
    if kind in ('item', 'journal', 'positions', 'smallbusiness'):
        body_end = c[:end]
    else:
        # keep the head (logo, addresses, title line); the positions and totals are replaced by the body
        cut = c.index('<text:p text:style-name="P7"/><table:table table:name="Tabelle1"')
        body_end = c[:cut]
    c = body_end + body(blocks or []) + reference('Verfügbare Felder – ' + title, groups, tid, title, has_barcode=(kind != 'journal')) + c[end:]
    def zipinfo(name, dt=None):
        zi = zipfile.ZipInfo(name, dt) if dt is not None else zipfile.ZipInfo(name)
        zi.create_system = 3
        return zi
    out = io.BytesIO()
    zo = zipfile.ZipFile(out, 'w')
    zo.writestr(zipinfo('mimetype'), files['mimetype'], compress_type=zipfile.ZIP_STORED)
    man = manifest
    if 'Pictures/logo.png' not in man:
        man = man.replace('</manifest:manifest>', ' <manifest:file-entry manifest:media-type="image/png" manifest:full-path="Pictures/logo.png"/>\n</manifest:manifest>')
    if kind != 'journal' and 'Pictures/barcode.png' not in man:
        man = man.replace('</manifest:manifest>', ' <manifest:file-entry manifest:media-type="image/png" manifest:full-path="Pictures/barcode.png"/>\n</manifest:manifest>')
    for n, d in files.items():
        if n in ('mimetype',):
            continue
        if n == 'content.xml':
            d = c.encode('utf-8')
        elif n == 'styles.xml' and styles_xml is not None:
            d = styles_xml.encode('utf-8')
        elif n == 'META-INF/manifest.xml':
            d = man.encode('utf-8')
        zo.writestr(zipinfo(n, (2026, 1, 1, 0, 0, 0)), d, compress_type=zipfile.ZIP_DEFLATED)
    zo.writestr(zipinfo('Pictures/logo.png', (2026, 1, 1, 0, 0, 0)), open(os.path.join(os.path.dirname(__file__), 'logo.png'), 'rb').read(), compress_type=zipfile.ZIP_STORED)
    if kind != 'journal':
        zo.writestr(zipinfo('Pictures/barcode.png', (2026, 1, 1, 0, 0, 0)), open(os.path.join(os.path.dirname(__file__), 'barcode.png'), 'rb').read(), compress_type=zipfile.ZIP_STORED)
    zo.close()
    data = out.getvalue()
    open(os.path.join(OUT, fname), 'wb').write(data)
    import xml.dom.minidom
    xml.dom.minidom.parseString(c.encode('utf-8'))
    return len(data)

item = fields('items', 'item.') + ITEM_EXTRA
contact_of = lambda p: fields('contacts', p) + [p + 'eori', p + 'peppolid', p + 'salutation']
product_fields = fields('products', 'product.') + ['product.hscode', 'product.origincountry', 'product.netweight']
positions = ['item.xtable1 (Positionstabelle: Tabelle mit dem Namen xtable1)']
# type, title, label of the total
TYPES = [
    (0, 'Rechnung', 'Rechnungsbetrag'), (2, 'Angebot', 'Angebotssumme'), (1, 'Auftrag', 'Auftragssumme'),
    (3, 'Lieferschein', 'Gesamtbetrag'), (4, 'Auftragsbestätigung', 'Auftragssumme'), (20, 'Gutschrift', 'Korrekturbetrag'),
    (21, 'Abschlagsrechnung', 'Rechnungsbetrag'), (22, 'Anzahlungsrechnung', 'Rechnungsbetrag'), (11, 'Vertrag', 'Gesamtbetrag'),
]
made = []
for tid, title, total in TYPES:
    g = [('Beleg', item + positions), ('Kontakt des Belegs', contact_of('item.contact.')), ('Firma', COMPANY)]
    made.append((tid, title, 'demo-%02d.odt' % tid, make('demo-%02d.odt' % tid, title, 'item', g, total_label=total, tid=tid)))

R = 'reminder.item.'
REMINDER = [('p', '{reminder.item.contact.salutation}'),
            ('p', 'unsere Rechnung Nr. {reminder.item.cnumber} vom {reminder.item.dateadded} über {reminder.item.grosvaluef} ist noch nicht vollständig bezahlt.'),
            ('t', [('Rechnungsnummer', '{reminder.item.cnumber}'), ('Rechnungsdatum', '{reminder.item.dateadded}'),
                   ('Fällig seit', '{reminder.item.paymentduedate}'), ('Rechnungsbetrag', '{reminder.item.grosvaluef}'),
                   ('Bereits bezahlt', '{reminder.item.paidvaluef}'), ('Offener Betrag', '{reminder.item.openvaluef}'),
                   ('Mahngebühr', '{reminder.extravaluef}'), ('Zu zahlen', '{reminder.totalf}'), ('Mahnstufe', '{reminder.stage}')]),
            ('p', '{reminder.description}'),
            ('p', 'Bitte überweisen Sie den Betrag innerhalb von 7 Tagen auf unser Konto:'),
            ('t', [('Kontoinhaber', '{reminder.item.paymentaccountholder}'), ('IBAN', '{reminder.item.paymentiban}'), ('BIC', '{reminder.item.paymentbic}'), ('Bank', '{reminder.item.paymentbank}')]),
            ('p', 'Sollten Sie inzwischen gezahlt haben, betrachten Sie dieses Schreiben bitte als gegenstandslos.'),
            ('p', 'Mit freundlichen Grüßen'), ('p', '{companyinfo.company}')]
CONTACT = [('t', [('Kundennummer', '{contact.cnumber}'), ('Firma', '{contact.company}'), ('Anrede', '{contact.title}'),
                  ('Vorname', '{contact.prename}'), ('Name', '{contact.cname}'), ('Straße', '{contact.street}'),
                  ('PLZ / Ort', '{contact.zip} {contact.city}'), ('Land', '{contact.country}'), ('Telefon', '{contact.mainphone}'),
                  ('Mobil', '{contact.mobilephone}'), ('Fax', '{contact.fax}'), ('E-Mail', '{contact.mailaddress}'),
                  ('Website', '{contact.website}'), ('Steuernummer', '{contact.taxnumber}'),
                  ('EORI', '{contact.eori}'), ('Peppol-ID', '{contact.peppolid}'), ('Bank', '{contact.bankname}'),
                  ('Kontoinhaber', '{contact.bankowner}'), ('IBAN', '{contact.bankaccount}'), ('BIC', '{contact.bankid}')]),
           ('h', 'Notizen'), ('p', '{contact.notes}')]
PRODUCT = [('t', [('Artikelnummer', '{product.cnumber}'), ('Bezeichnung', '{product.cname}'), ('Beschreibung', '{product.description}'),
                  ('Einheit', '{product.measure}'), ('Preis netto', '{product.externalnetvalue}'), ('Steuersatz', '{product.taxpercentvalue}'),
                  ('Preis brutto', '{product.externalbrutvalue}'), ('EAN', '{product.ean}'), ('Referenz', '{product.reference}'),
                  ('Zolltarifnr. (HS-Code)', '{product.hscode}'), ('Ursprungsland', '{product.origincountry}'), ('Eigenmasse (kg)', '{product.netweight}'),
                  ('Warengruppe', '{product.productgroup.cname}'), ('Hersteller', '{product.manufacturer}'), ('Lieferant', '{product.supplier}'),
                  ('Link', '{product.url}')])]
SERVICE = [('t', [('Leistungsnummer', '{product.cnumber}'), ('Bezeichnung', '{product.cname}'), ('Einheit', '{product.measure}'),
                  ('Preis netto', '{product.externalnetvalue}'), ('Steuersatz', '{product.taxpercentvalue}'),
                  ('Preis brutto', '{product.externalbrutvalue}'), ('Warengruppe', '{product.productgroup.cname}')]),
           ('h', 'Beschreibung'), ('p', '{product.description}')]
CONVERSATION = [('t', [('Datum', '{conversation.date}'), ('Betreff', '{conversation.cname}'),
                       ('Gesprächspartner', '{conversation.contact.fullname}'), ('Telefon', '{conversation.contact.mainphone}')]),
                ('h', 'Inhalt'), ('p', '{conversation.content}')]
ACTIVITY_TOTAL = [('t', [('Gesamtbetrag (brutto)', '{item.grosvaluef}')])]
# mass print (Serienbrief): a letter to each chosen contact with the text written in the mass print view
MASSPRINT = [('p', '{massprint.intro} {contact.fullname},'), ('p', '{massprint.content}'),
             ('p', 'Mit freundlichen Grüßen'), ('p', '{companyinfo.company}')]
massprint_fields = ['massprint.' + k for k in ['cname', 'intro', 'gender', 'content', 'dateadded', 'addedby']]
reminder_fields = [f for f in fields('reminders', 'reminder.') if f != 'reminder.itemsids' and f != 'reminder.stagesids'] + ['reminder.stage', 'reminder.count', 'reminder.extravaluef', 'reminder.totalf']
OTHERS = [
    (7, 'Mahnung zu Rechnung', 'other', [('Mahnung', reminder_fields), ('Rechnung', fields('items', R) + [R + 'grosvaluef', R + 'paidvaluef', R + 'openvaluef', R + 'paymentduedate', R + 'paymentaccountholder', R + 'paymentiban', R + 'paymentbic', R + 'paymentbank']), ('Firma', COMPANY)],
     dict(prefix=R, cprefix=R + 'contact.', blocks=REMINDER, date_field='reminder.dateadded')),
    (8, 'Kontaktdatenblatt', 'other', [('Kontakt', contact_of('contact.')), ('Firma', COMPANY)], dict(prefix='contact.', cprefix='contact.', blocks=CONTACT)),
    (5, 'Artikeldatenblatt', 'other', [('Artikel', product_fields), ('Firma', COMPANY)], dict(prefix='product.', cprefix='product.', blocks=PRODUCT, addressee=False)),
    (6, 'Leistungsbeschreibung', 'other', [('Dienstleistung', product_fields), ('Firma', COMPANY)], dict(prefix='product.', cprefix='product.', blocks=SERVICE, addressee=False)),
    (10, 'Bestellung', 'positions', [('Bestellung', fields('productorders', 'productorder.') + ['productorder.xtable1']), ('Lieferant', contact_of('productorder.contact.')), ('Firma', COMPANY)],
     dict(prefix='productorder.', cprefix='productorder.contact.', total_label='Bestellsumme')),
    (12, 'Gesprächsnotiz', 'other', [('Gespräch', fields('conversations', 'conversation.')), ('Kontakt', contact_of('conversation.contact.')), ('Firma', COMPANY)],
     dict(prefix='conversation.', cprefix='conversation.contact.', blocks=CONVERSATION)),
    (14, 'Tätigkeitsliste', 'positions', [('Tätigkeitsliste', fields('activitylists', 'activitylist.') + ['activitylist.grosvaluef', 'activitylist.xtable1']), ('Kontakt', contact_of('activitylist.contact.')), ('Firma', COMPANY)],
     dict(prefix='activitylist.', cprefix='activitylist.contact.', totals=ACTIVITY_TOTAL)),
    (9, 'Journal', 'journal', [('Journal', JOURNAL_FIELDS), ('Firma', COMPANY)], {}),
    (13, 'Serienbrief', 'other', [('Serienbrief', massprint_fields), ('Kontakt', contact_of('contact.')), ('Firma', COMPANY)],
     dict(prefix='contact.', cprefix='contact.', blocks=MASSPRINT, date_field='massprint.dateadded')),
]
for tid, title, kind, g, kw in OTHERS:
    made.append((tid, title, 'demo-%02d.odt' % tid, make('demo-%02d.odt' % tid, title, kind, g, tid=tid, **kw)))
# the invoice of a small business (the default invoice template when "Kleinunternehmer" is chosen at the first start)
KU_COMPANY = COMPANY + ['companyinfo.smallbusinessnote', 'companyinfo.smallbusinessid']
g = [('Beleg', item + positions), ('Kontakt des Belegs', contact_of('item.contact.')), ('Firma', KU_COMPANY)]
made.append((0, 'Rechnung Kleinunternehmer', 'demo-00-ku.odt',
             make('demo-00-ku.odt', 'Rechnung', 'smallbusiness', g, total_label='Rechnungsbetrag', tid=0)))

# ---- Customs Commercial Invoice (Handelsrechnung / Commercial Invoice, Type 0, format 1,2,4,14,15,16,5,6):
# extra downloadable template for extra-EU export / customs clearance with Seller & Buyer EORI, VAT ID,
# Consignee / Delivery Address, Incoterms, Net/Gross Weight, Packages, HS code, Country of origin, and signature block
COMMERCIAL_BLOCKS = [
    ('h', 'Customs & Export Details / Zoll- und Ausfuhrangaben'),
    ('t', [('Exporter EORI / USt-IdNr.', '{companyinfo.eori} / {companyinfo.vatid}'),
           ('Importer EORI / VAT ID', '{item.contact.eori} / {item.contact.taxnumber}'),
           ('Consignee / Lieferadresse', '{item.contact.deliveryaddress.company} {item.contact.deliveryaddress.cname}, {item.contact.deliveryaddress.street}, {item.contact.deliveryaddress.zip} {item.contact.deliveryaddress.city}, {item.contact.deliveryaddress.country}'),
           ('Incoterms® / Currency', '{item.incoterms} · {item.currency}'),
           ('Net / Gross weight (kg) · Packages', 'Net: {item.netweight} kg · Gross: {item.grossweight} kg · Packages: {item.packages}')]),
    ('p', 'The exporter of the products covered by this document declares that, except where otherwise clearly indicated, these products are of preferential origin. We declare that the particulars given in this invoice are true and correct.'),
]
made.append((0, 'Handelsrechnung Export', 'demo-00-commercial.odt',
             make('demo-00-commercial.odt', 'Handelsrechnung / Commercial Invoice', 'item', g,
                  blocks=COMMERCIAL_BLOCKS, total_label='Total / Rechnungsbetrag', tid=0)))

# the regular invoice template (imported on first start): the base with the sender line from the
# company information and the name only once
def write_odt(fname, c):
    def zipinfo(name, dt=None):
        zi = zipfile.ZipInfo(name, dt) if dt is not None else zipfile.ZipInfo(name)
        zi.create_system = 3
        return zi
    out = io.BytesIO()
    zo = zipfile.ZipFile(out, 'w')
    zo.writestr(zipinfo('mimetype'), files['mimetype'], compress_type=zipfile.ZIP_STORED)
    for n, d in files.items():
        if n == 'mimetype':
            continue
        if n == 'content.xml':
            d = c.encode('utf-8')
        zo.writestr(zipinfo(n, (2026, 1, 1, 0, 0, 0)), d, compress_type=zipfile.ZIP_DEFLATED)
    zo.close()
    open(os.path.join(OUT, fname), 'wb').write(out.getvalue())
    return len(out.getvalue())
inv = compact_qr(vat_id(service_date(vat_layout(company_zip(content.replace(SENDER[0], SENDER[1], 1))))))
inv, n = DUPLICATE_NAME.subn('', inv, 1)
assert n == 1
made.append((0, 'Rechnung (Standard)', 'invoice.odt', write_odt('invoice.odt', inv)))
for m in made:
    print(m)
print({t: len(cols.get(t, [])) for t in ['items', 'contacts', 'products', 'reminders', 'productorders', 'conversations', 'activitylists']})

# ---- download copies for the wiki (tools/templates): the demo templates with readable
# names and the receipt template of the cash register; same files as in the jar
DOWNLOAD = os.path.join(REPO, 'tools/templates')
def slug(t):
    for a, b in (('ä', 'ae'), ('ö', 'oe'), ('ü', 'ue'), ('Ä', 'Ae'), ('Ö', 'Oe'), ('Ü', 'Ue'), ('ß', 'ss')):
        t = t.replace(a, b)
    return re.sub(r'[^A-Za-z0-9]+', '-', t).strip('-')
for f in os.listdir(DOWNLOAD):
    if f.endswith('.odt'):
        os.remove(os.path.join(DOWNLOAD, f))
for tid, title, fname, size in sorted(m for m in made if m[2].startswith('demo-')):
    shutil.copyfile(os.path.join(OUT, fname), os.path.join(DOWNLOAD, 'Demo-%02d-%s.odt' % (tid, slug(title))))
shutil.copyfile(os.path.join(REPO, 'src/main/resources/extra/Kassenbon.odt'), os.path.join(DOWNLOAD, 'Kassenbon.odt'))
print(sorted(os.listdir(DOWNLOAD)))
