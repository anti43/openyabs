"""Referenz-Prüfer für Regelpakete (Format 1.2).

Prüft: JSON-Schema (falls jsonschema installiert), eindeutige IDs, alle Querverweise,
Formelsyntax & Ergebnistyp, Einheiten-Dimensionen, Tabellenaufrufe, Zyklen zwischen
Formeln, Ersatzverfahren, Verifizierungsstand (inkl. TODO-/Leerwert-Sperren),
und RFC-8785-konformen SHA-256 (JCS, ohne $schema).

Dient als ausführbare Spezifikation für den Java-Importer im yabs-Plugin
(sowie den Bedingungs-/Formel-Parser der Tablet-App).

Aufruf: python3 -I pruefe_regelpaket_v1.2.py <schema.json> <paket.json> [--katalog <variablenkatalog.json>]

Ohne --katalog werden Katalog-Verweise (Existenz, Datentyp, Einheit/Dimension, Ebene, Rolle)
nicht geprüft; es erscheint eine Warnung. Erwartetes Katalogformat (Version 1.0):
  {"version": "1.0", "variablen": [{"id": "stromkreis.schleifenimpedanz_ZS",
    "ebene": "stromkreis", "datentyp": "zahl" | "bool" | "code" | "code_liste" | "text",
    "einheit": "Ohm" | null, "rolle": "stammdatum" | "messwert" | "abgeleitet",
    "auswahllisteRef": "netzsystem" | null,
    "qualifikatorErlaubt": true | false (optional, nur bei zahl + messwert)}, ...]}
Vererbte (wirksame) Werte wie das Netzsystem eines Stromkreises stehen im Katalog als
eigene abgeleitete IDs unter "wirksam.*" (rolle "abgeleitet").
"""
from decimal import Decimal
import hashlib
import json
import math
import re
import sys

try:
    import jsonschema
except ImportError:
    jsonschema = None

# ---------------------------------------------------------------- Einheiten / Dimensionen
DIMENSIONEN = {
    "1": "dimensionslos",
    "Prozent": "prozent",
    "mOhm": "widerstand",
    "Ohm": "widerstand",
    "kOhm": "widerstand",
    "MOhm": "widerstand",
    "GOhm": "widerstand",
    "mV": "spannung",
    "V": "spannung",
    "mA": "strom",
    "A": "strom",
    "kA": "strom",
    "ms": "zeit",
    "s": "zeit",
    "Hz": "frequenz",
    "Grad_C": "temperatur",
    "K": "temperaturdifferenz",
    "mm2": "querschnitt",
    "m": "laenge",
    "Monate": "dauer",
    "Jahre": "dauer",
}

# Ebenen-Variablen beziehen sich auf den nächsten Vorfahren dieser Ebene in der tatsächlichen
# Vorfahrenkette. 'verteiler' und 'rcd' sind gleichrangig, weil ein RCD sowohl unter als auch
# über einem (Unter-)Verteiler hängen kann; unzulässig sind nur echte Kind-Ebenen.
EBENEN_RANG = {
    "objekt": 0,
    "bereich": 1,
    "verteiler": 2,
    "rcd": 2,
    "stromkreis": 3,
}
CHECKLISTEN_EBENEN = ("objekt", "bereich", "verteiler")


def gleiche_dimension(e1, e2):
    if e1 is None and e2 is None:
        return True
    if e1 is None or e2 is None:
        return False
    return DIMENSIONEN.get(e1) is not None and DIMENSIONEN.get(e1) == DIMENSIONEN.get(e2)


# ---------------------------------------------------------------- Formelsprache
TOKEN = re.compile(
    r"\s*(?:(?P<zahl>\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)"
    r"|(?P<text>\"[^\"]*\")"
    r"|(?P<op><=|>=|==|!=|[-+*/^()<>,\[\]])"
    r"|(?P<name>[A-Za-z_][A-Za-z0-9_]*))"
)
SCHLUESSELWOERTER = {"und", "oder", "nicht", "in", "wahr", "falsch"}
FUNKTIONEN = {
    "min": (2, None),
    "max": (2, None),
    "abs": (1, 1),
    "wurzel": (1, 1),
    "wenn": (3, 3),
    "vorhanden": (1, 1),
    "tabelle": (3, None),
}
# "TODO" als eigenständiges Wort (Groß-/Kleinschreibung egal, auch "TODOs", "TODO:"),
# aber nicht als Wortteil wie in "Fotodokumentation".
TODO_RE = re.compile(r"(?<![^\W\d_])todos?(?![^\W\d_])", re.IGNORECASE)
KATALOG_ID_RE = re.compile(r"[a-z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+")
MAX_SICHERE_GANZZAHL = 2**53
# Schlüssel, deren Werte Bezeichner/Verweise sind und nicht auf TODO geprüft werden
TODO_IGNORIERTE_SCHLUESSEL = {"id", "ref", "quelleId", "formelId", "mangelschemaId", "klasseCode",
                              "auswahllisteRef", "ersatzverfahrenFuer", "messgroesse",
                              "katalogVariable", "variable", "vorgaengerPaketId"}


class FormelFehler(Exception):
    pass


def tokenize(s):
    pos, out = 0, []
    s = s.rstrip()
    while pos < len(s):
        m = TOKEN.match(s, pos)
        if not m or m.end() == pos:
            raise FormelFehler(f"unerwartetes Zeichen an Position {pos}: {s[pos:pos+10]!r}")
        art = m.lastgroup
        out.append((art, m.group(art)))
        pos = m.end()
    return out


class Parser:
    """Rekursiver Abstieg mit statischer Typprüfung ('bool' | 'zahl' | 'text' | 'unbekannt').

    ``typen`` ordnet deklarierten Variablennamen ihren Typ zu (aus der Variablendeklaration
    bzw. dem Variablenkatalog). 'unbekannt' wird toleriert (z. B. Code-Werte ohne Katalog),
    jeder statisch erkennbare Typkonflikt ist ein Formelfehler.
    """

    def __init__(self, text, typen=None):
        self.t = tokenize(text)
        self.i = 0
        self.typen = typen or {}
        self.namen = set()
        self.aufrufe = []  # (funktion, [argumente als (art, wert)])
        self.ergebnis_typ = "unbekannt"

    def peek(self):
        return self.t[self.i] if self.i < len(self.t) else (None, None)

    def nimm(self, wert=None):
        art, w = self.peek()
        if art is None or (wert is not None and w != wert):
            raise FormelFehler(f"erwartet {wert!r}, gefunden {w!r}")
        self.i += 1
        return art, w

    @staticmethod
    def erwarte(typ, erlaubt, kontext):
        if typ != "unbekannt" and typ not in erlaubt:
            raise FormelFehler(f"{kontext} erwartet {'/'.join(erlaubt)}, gefunden {typ}")

    def parse(self):
        self.ergebnis_typ = self.oder()
        if self.i != len(self.t):
            raise FormelFehler(f"überzähliges Element: {self.peek()[1]!r}")
        return self

    def oder(self):
        t = self.und()
        while self.peek()[1] == "oder":
            self.erwarte(t, ("bool",), "'oder'")
            self.nimm()
            self.erwarte(self.und(), ("bool",), "'oder'")
            t = "bool"
        return t

    def und(self):
        t = self.nicht()
        while self.peek()[1] == "und":
            self.erwarte(t, ("bool",), "'und'")
            self.nimm()
            self.erwarte(self.nicht(), ("bool",), "'und'")
            t = "bool"
        return t

    def nicht(self):
        if self.peek()[1] == "nicht":
            self.nimm()
            self.erwarte(self.nicht(), ("bool",), "'nicht'")
            return "bool"
        return self.vergleich()

    def vergleich(self):
        t = self.summe()
        w = self.peek()[1]
        if w in ("<", "<=", ">", ">="):
            self.nimm()
            t2 = self.summe()
            self.erwarte(t, ("zahl",), f"'{w}'")
            self.erwarte(t2, ("zahl",), f"'{w}'")
            return "bool"
        if w in ("==", "!="):
            self.nimm()
            t2 = self.summe()
            if "unbekannt" not in (t, t2) and t != t2:
                raise FormelFehler(f"'{w}' vergleicht {t} mit {t2}")
            return "bool"
        if w == "in":
            self.erwarte(t, ("zahl", "text"), "'in'")
            self.nimm()
            self.nimm("[")
            self.literal()
            while self.peek()[1] == ",":
                self.nimm()
                self.literal()
            self.nimm("]")
            return "bool"
        return t

    def literal(self):
        art, w = self.nimm()
        if art == "op" and w == "-":
            art2, w2 = self.nimm()
            if art2 != "zahl":
                raise FormelFehler(f"nach '-' in Listen nur Zahl erlaubt, gefunden {w2!r}")
            return
        if art not in ("zahl", "text"):
            raise FormelFehler(f"in Listen nur Zahlen/Texte erlaubt, gefunden {w!r}")

    def summe(self):
        t = self.produkt()
        while self.peek()[1] in ("+", "-"):
            op = self.nimm()[1]
            self.erwarte(t, ("zahl",), f"'{op}'")
            self.erwarte(self.produkt(), ("zahl",), f"'{op}'")
            t = "zahl"
        return t

    def produkt(self):
        t = self.potenz()
        while self.peek()[1] in ("*", "/"):
            op = self.nimm()[1]
            self.erwarte(t, ("zahl",), f"'{op}'")
            self.erwarte(self.potenz(), ("zahl",), f"'{op}'")
            t = "zahl"
        return t

    def potenz(self):
        t = self.unaer()
        if self.peek()[1] == "^":
            self.nimm()
            self.erwarte(t, ("zahl",), "'^'")
            self.erwarte(self.potenz(), ("zahl",), "'^'")
            return "zahl"
        return t

    def unaer(self):
        if self.peek()[1] == "-":
            self.nimm()
            self.erwarte(self.unaer(), ("zahl",), "unäres '-'")
            return "zahl"
        return self.primaer()

    def primaer(self):
        art, w = self.nimm()
        if art == "zahl":
            return "zahl"
        if art == "text":
            return "text"
        if w in ("wahr", "falsch"):
            return "bool"
        if w == "(":
            t = self.oder()
            self.nimm(")")
            return t
        if art == "name" and w not in SCHLUESSELWOERTER:
            if self.peek()[1] == "(":
                if w not in FUNKTIONEN:
                    raise FormelFehler(f"unbekannte Funktion {w}()")
                self.nimm("(")
                args = []
                arg_typen = []
                if self.peek()[1] != ")":
                    a, at = self.argument()
                    args.append(a)
                    arg_typen.append(at)
                    while self.peek()[1] == ",":
                        self.nimm()
                        a, at = self.argument()
                        args.append(a)
                        arg_typen.append(at)
                self.nimm(")")
                lo, hi = FUNKTIONEN[w]
                if len(args) < lo or (hi is not None and len(args) > hi):
                    raise FormelFehler(f"{w}() mit falscher Argumentanzahl ({len(args)})")
                self.aufrufe.append((w, args))
                if w == "vorhanden":
                    if args[0][0] != "name":
                        raise FormelFehler("vorhanden() erwartet genau einen Variablennamen")
                    return "bool"
                if w == "wenn":
                    self.erwarte(arg_typen[0], ("bool",), "wenn() Bedingung")
                    a, b = arg_typen[1], arg_typen[2]
                    if a == "unbekannt":
                        return b
                    if b == "unbekannt" or a == b:
                        return a
                    raise FormelFehler(f"wenn() liefert je nach Zweig {a} oder {b}")
                if w == "tabelle":
                    for at in arg_typen[2:]:
                        self.erwarte(at, ("zahl", "text"), "tabelle() Schlüssel")
                    return "zahl"
                for at in arg_typen:
                    self.erwarte(at, ("zahl",), f"{w}()")
                return "zahl"
            self.namen.add(w)
            return self.typen.get(w, "unbekannt")
        raise FormelFehler(f"unerwartet: {w!r}")

    def argument(self):
        art, w = self.peek()
        start = self.i
        typ = self.oder()
        if self.i == start + 1:
            return (art, w), typ
        return ("ausdruck", None), typ


# ---------------------------------------------------------------- RFC 8785 (JCS)
def _jcs_number(val):
    """ECMAScript / RFC 8785 konforme Zahlenformatierung."""
    if isinstance(val, bool):
        return "true" if val else "false"
    if isinstance(val, int):
        if abs(val) <= MAX_SICHERE_GANZZAHL:
            return str(val)
        # RFC 8785: Zahlen sind IEEE-754-Doubles; größere Ganzzahlen wie ECMAScript ausgeben
        try:
            val = float(val)
        except OverflowError:
            raise ValueError(f"Zahl außerhalb des IEEE-754-Bereichs: {val}") from None
    if not math.isfinite(val):
        raise ValueError(f"Nicht-endliche Zahl im JSON nicht zulässig: {val}")
    if val == 0.0:
        return "0"
    sign = "-" if val < 0 else ""
    av = abs(val)
    # Kurze exakte IEEE-754-Dezimaldarstellung (Python repr für float nutzt dtoa shortest-roundtrip)
    d = Decimal(repr(av)).normalize()
    sign_flag, digits, exp = d.as_tuple()
    # Exponentialposition wie in ECMAScript Number.prototype.toString() (n = Anzahl Stellen vor Dezimalpunkt)
    k = len(digits)
    n = k + exp
    dig = "".join(str(x) for x in digits)
    if k <= n <= 21:
        s = dig + ("0" * (n - k))
    elif 0 < n <= 21:
        s = dig[:n] + "." + dig[n:]
    elif -6 < n <= 0:
        s = "0." + ("0" * (-n)) + dig
    else:
        e = n - 1
        e_sign = "+" if e >= 0 else "-"
        if k == 1:
            s = f"{dig}e{e_sign}{abs(e)}"
        else:
            s = f"{dig[0]}.{dig[1:]}e{e_sign}{abs(e)}"
    return sign + s


def _jcs_string(s):
    out = ['"']
    for ch in s:
        cp = ord(ch)
        if ch == '"':
            out.append('\\"')
        elif ch == "\\":
            out.append("\\\\")
        elif cp == 0x08:
            out.append("\\b")
        elif cp == 0x09:
            out.append("\\t")
        elif cp == 0x0A:
            out.append("\\n")
        elif cp == 0x0C:
            out.append("\\f")
        elif cp == 0x0D:
            out.append("\\r")
        elif cp < 0x20:
            out.append(f"\\u{cp:04x}")
        else:
            out.append(ch)
    out.append('"')
    return "".join(out)


def _utf16_sort_key(s):
    return s.encode("utf-16-be")


def jcs_dumps(obj):
    """Kanonische Serialisierung gemäß RFC 8785 (JCS)."""
    if obj is None:
        return "null"
    if isinstance(obj, bool):
        return "true" if obj else "false"
    if isinstance(obj, (int, float)):
        return _jcs_number(obj)
    if isinstance(obj, str):
        return _jcs_string(obj)
    if isinstance(obj, list):
        return "[" + ",".join(jcs_dumps(x) for x in obj) + "]"
    if isinstance(obj, dict):
        items = sorted(obj.items(), key=lambda kv: _utf16_sort_key(kv[0]))
        return "{" + ",".join(f"{_jcs_string(k)}:{jcs_dumps(v)}" for k, v in items) + "}"
    raise TypeError(f"Nicht serialisierbarer Typ: {type(obj)}")


def kanonischer_text(paket):
    # $schema ist ein reiner Editor-Hinweis und nicht Teil des fachlichen Prüfwerts
    kopie = {k: v for k, v in paket.items() if k != "$schema"}
    return jcs_dumps(kopie)


def kanonischer_hash(paket):
    return hashlib.sha256(kanonischer_text(paket).encode("utf-8")).hexdigest()


# ---------------------------------------------------------------- Prüfung
class DoppelterSchluessel(ValueError):
    pass


def _ohne_doppelte_schluessel(paare):
    obj = {}
    for k, v in paare:
        if k in obj:
            raise DoppelterSchluessel(f"JSON-Schlüssel doppelt: {k!r}")
        obj[k] = v
    return obj


def lade_json(pfad):
    """Lädt JSON nach I-JSON (RFC 7493, Voraussetzung für RFC 8785): doppelte Schlüssel
    und nicht-endliche Zahlen (NaN/Infinity) werden abgelehnt."""
    def keine_sonderzahl(c):
        raise ValueError(f"Nicht-endliche Zahl im JSON nicht zulässig: {c}")
    with open(pfad, encoding="utf-8") as f:
        return json.load(f, object_pairs_hook=_ohne_doppelte_schluessel, parse_constant=keine_sonderzahl)


def _zu_grosse_ganzzahlen(obj, pfad, out):
    if isinstance(obj, bool):
        return
    if isinstance(obj, int) and abs(obj) > MAX_SICHERE_GANZZAHL:
        out.append(pfad or "/")
    elif isinstance(obj, dict):
        for k, v in obj.items():
            _zu_grosse_ganzzahlen(v, f"{pfad}/{k}", out)
    elif isinstance(obj, list):
        for i, v in enumerate(obj):
            _zu_grosse_ganzzahlen(v, f"{pfad}/{i}", out)


def _texte_mit_todo(obj, pfad, out):
    """Sammelt TODO-Fundstellen in Textwerten eines Eintrags; verschachtelte Einträge mit
    eigenem Nachweis werden übersprungen (sie werden selbst geprüft)."""
    if isinstance(obj, str):
        if TODO_RE.search(obj):
            out.append(pfad)
    elif isinstance(obj, dict):
        for k, v in obj.items():
            if k == "nachweis" or k in TODO_IGNORIERTE_SCHLUESSEL:
                continue
            if isinstance(v, dict) and "nachweis" in v:
                continue
            if isinstance(v, list):
                for i, x in enumerate(v):
                    if not (isinstance(x, dict) and "nachweis" in x):
                        _texte_mit_todo(x, f"{pfad}/{k}/{i}", out)
                continue
            _texte_mit_todo(v, f"{pfad}/{k}", out)


def lade_katalog(pfad, fehler):
    try:
        k = lade_json(pfad)
    except (ValueError, OSError) as e:
        fehler.append(f"Variablenkatalog {pfad}: {e}")
        return None
    if not isinstance(k, dict) or not isinstance(k.get("version"), str) or not isinstance(k.get("variablen"), list):
        fehler.append("Variablenkatalog: erwartet {\"version\": \"…\", \"variablen\": [...]}")
        return None
    eintraege = {}
    for i, v in enumerate(k["variablen"]):
        if not isinstance(v, dict) or not isinstance(v.get("id"), str):
            fehler.append(f"Variablenkatalog /variablen/{i}: id fehlt")
            continue
        if v["id"] in eintraege:
            fehler.append(f"Variablenkatalog: ID doppelt: {v['id']}")
        if v.get("datentyp") not in ("zahl", "bool", "code", "code_liste", "text"):
            fehler.append(f"Variablenkatalog {v['id']}: datentyp muss zahl/bool/code/code_liste/text sein")
        if v.get("datentyp") == "zahl" and v.get("einheit") not in DIMENSIONEN:
            fehler.append(f"Variablenkatalog {v['id']}: Zahl ohne gültige Einheit")
        if v.get("ebene") is not None and v.get("ebene") not in EBENEN_RANG:
            fehler.append(f"Variablenkatalog {v['id']}: unbekannte Ebene {v.get('ebene')!r}")
        if "qualifikatorErlaubt" in v:
            if not isinstance(v["qualifikatorErlaubt"], bool):
                fehler.append(f"Variablenkatalog {v['id']}: qualifikatorErlaubt muss true/false sein")
            elif v["qualifikatorErlaubt"] and (v.get("datentyp") != "zahl" or v.get("rolle") != "messwert"):
                fehler.append(f"Variablenkatalog {v['id']}: qualifikatorErlaubt nur bei datentyp 'zahl' und rolle 'messwert'")
        eintraege[v["id"]] = v
    return {"version": k["version"], "variablen": eintraege}


KATALOG_TYP = {"zahl": "zahl", "bool": "bool", "code": "text", "text": "text"}


def pruefe(schema_pfad, paket_pfad, katalog_pfad=None):
    fehler, warnungen = [], []
    schema = lade_json(schema_pfad)
    try:
        paket = lade_json(paket_pfad)
    except ValueError as e:
        return [f"JSON: {e}"], warnungen, None, 0, 0

    if jsonschema is not None:
        v = jsonschema.Draft202012Validator(schema, format_checker=jsonschema.FormatChecker())
        for e in sorted(v.iter_errors(paket), key=lambda e: list(e.absolute_path)):
            pfad = "/".join(str(p) for p in e.absolute_path)
            fehler.append(f"Schema: /{pfad}: {e.message}")
        if fehler:
            return fehler, warnungen, paket, 0, 0
    else:
        warnungen.append("Python-Paket 'jsonschema' nicht installiert – JSON-Schema-Prüfung übersprungen, nur Fachlogik geprüft.")

    grosse = []
    _zu_grosse_ganzzahlen(paket, "", grosse)
    for pf in grosse:
        fehler.append(f"{pf}: Ganzzahl größer als 2^53 – nicht verlustfrei als IEEE-754-Double darstellbar (RFC 8785)")

    # Grundprüfung Paket-Metadaten
    meta = paket["paket"]

    katalog = None
    if katalog_pfad:
        katalog = lade_katalog(katalog_pfad, fehler)
        if katalog and katalog["version"] != meta["benoetigtKatalogVersion"]:
            fehler.append(
                f"Paket benötigt Variablenkatalog {meta['benoetigtKatalogVersion']}, vorhanden ist {katalog['version']}"
            )
    else:
        warnungen.append("Kein Variablenkatalog angegeben (--katalog) – Katalog-Verweise nicht geprüft.")
    kvars = katalog["variablen"] if katalog else None

    def katalog_eintrag(var_id, ort):
        if kvars is None:
            return None
        e = kvars.get(var_id)
        if e is None:
            fehler.append(f"{ort}: {var_id!r} nicht im Variablenkatalog")
        return e
    if meta.get("gueltigBis") and meta["gueltigBis"] < meta["gueltigAb"]:
        fehler.append(f"Paket {meta['id']}: gueltigBis ({meta['gueltigBis']}) liegt vor gueltigAb ({meta['gueltigAb']})")

    # global eindeutige IDs
    ids = {}
    for abschnitt in (
        "quellen", "begriffe", "auswahllisten", "parameter", "tabellen", "formeln",
        "pruefregeln", "plausibilitaet", "mangelschemata", "rechtsrahmen",
        "checklisten", "textbausteine",
    ):
        for eintrag in paket[abschnitt]:
            if eintrag["id"] in ids:
                fehler.append(f"ID doppelt: {eintrag['id']} ({abschnitt} und {ids[eintrag['id']]})")
            ids[eintrag["id"]] = abschnitt
    for cl in paket["checklisten"]:
        for g in cl["gruppen"]:
            for x in [g] + g["punkte"]:
                if x["id"] in ids:
                    fehler.append(f"ID doppelt: {x['id']}")
                ids[x["id"]] = "checklisten"
    for rr in paket["rechtsrahmen"]:
        for pv in rr.get("prueffristVorschlaege") or []:
            if pv["id"] in ids:
                fehler.append(f"ID doppelt: {pv['id']} (rechtsrahmen.prueffristVorschlaege und {ids[pv['id']]})")
            ids[pv["id"]] = "rechtsrahmen.prueffristVorschlaege"

    quellen = {q["id"]: q for q in paket["quellen"]}
    listen = {a["id"]: {e["code"] for e in a["eintraege"]} for a in paket["auswahllisten"]}
    for a in paket["auswahllisten"]:
        if len(listen[a["id"]]) != len(a["eintraege"]):
            fehler.append(f"Auswahlliste {a['id']}: Code doppelt")
    parameter = {p["id"]: p for p in paket["parameter"]}
    tabellen = {t["id"]: t for t in paket["tabellen"]}
    formeln = {f["id"]: f for f in paket["formeln"]}
    pruefregeln = {r["id"]: r for r in paket["pruefregeln"]}
    schemata = {s["id"]: {k["code"] for k in s["klassen"]} for s in paket["mangelschemata"]}
    bausteine = {t["id"] for t in paket["textbausteine"]}

    # alle Nachweise einsammeln
    nachweise = []

    def sammle(obj, pfad):
        if isinstance(obj, dict):
            if "nachweis" in obj:
                nachweise.append((pfad, obj["nachweis"], obj))
            for k, w in obj.items():
                if k != "nachweis":
                    sammle(w, f"{pfad}/{k}")
        elif isinstance(obj, list):
            for i, w in enumerate(obj):
                sammle(w, f"{pfad}/{i}")

    sammle(paket, "")

    for pfad, n, eintrag in nachweise:
        if n["quelleId"] not in quellen:
            fehler.append(f"{pfad}: unbekannte quelleId {n['quelleId']}")
        if n["verified"]:
            if TODO_RE.search(n["fundstelle"] or ""):
                fehler.append(f"{pfad}: verified=true, aber fundstelle enthält TODO")
            if not n.get("verifiedBy") or len(n["verifiedBy"].strip()) < 2:
                fehler.append(f"{pfad}: verified=true, aber verifiedBy fehlt")
            if not n.get("verifiedAt"):
                fehler.append(f"{pfad}: verified=true, aber verifiedAt fehlt")
            q = quellen.get(n["quelleId"])
            if q and TODO_RE.search(q.get("ausgabe") or ""):
                fehler.append(f"{pfad}: verified=true, aber Quelle {q['id']} hat TODO in ausgabe")

    # TODO-Prüfung auf allen Textfeldern verifizierter Einträge
    for pfad, n, eintrag in nachweise:
        if not n["verified"]:
            continue
        treffer = []
        _texte_mit_todo(eintrag, pfad, treffer)
        for t in treffer:
            fehler.append(f"{t}: verified=true, aber Text enthält TODO")

    # Leere Werte bei verified=true
    for p in paket["parameter"]:
        if p["nachweis"]["verified"] and p["wert"] is None:
            fehler.append(f"Parameter {p['id']}: verified=true, aber wert=null")
    for pl in paket["plausibilitaet"]:
        if pl["nachweis"]["verified"] and pl["warnenWennKleiner"] is None and pl["warnenWennGroesser"] is None:
            fehler.append(f"Plausibilität {pl['id']}: verified=true, aber weder warnenWennKleiner noch warnenWennGroesser gesetzt")
        if (
            pl["warnenWennKleiner"] is not None
            and pl["warnenWennGroesser"] is not None
            and pl["warnenWennKleiner"] >= pl["warnenWennGroesser"]
        ):
            fehler.append(f"Plausibilität {pl['id']}: warnenWennKleiner >= warnenWennGroesser")

    # Tabellen
    for t in paket["tabellen"]:
        knamen = [s["name"] for s in t["schluessel"]]
        snamen = [s["name"] for s in t["spalten"]]
        gesehen = set()
        if t["nachweis"]["verified"] and not t["zeilen"]:
            fehler.append(f"Tabelle {t['id']}: verified=true, aber keine Zeilen vorhanden")
        for i, z in enumerate(t["zeilen"]):
            if sorted(z["schluessel"]) != sorted(knamen):
                fehler.append(f"Tabelle {t['id']} Zeile {i}: Schlüssel passen nicht zu {knamen}")
                continue
            if sorted(z["werte"]) != sorted(snamen):
                fehler.append(f"Tabelle {t['id']} Zeile {i}: Spalten passen nicht zu {snamen}")
            key = tuple(z["schluessel"][k] for k in knamen)
            if key in gesehen:
                fehler.append(f"Tabelle {t['id']}: Zeile mit Schlüssel {key} doppelt")
            gesehen.add(key)
            for s in t["schluessel"]:
                wert = z["schluessel"][s["name"]]
                if s["typ"] == "code" and s.get("auswahllisteRef"):
                    if s["auswahllisteRef"] not in listen:
                        fehler.append(f"Tabelle {t['id']}: unbekannte Auswahlliste {s['auswahllisteRef']}")
                    elif wert not in listen[s["auswahllisteRef"]]:
                        fehler.append(f"Tabelle {t['id']} Zeile {i}: Code {wert!r} nicht in {s['auswahllisteRef']}")
                elif s["typ"] == "zahl" and not isinstance(wert, (int, float)):
                    fehler.append(f"Tabelle {t['id']} Zeile {i}: Schlüssel {s['name']} muss eine Zahl sein")
            if t["nachweis"]["verified"] and any(w is None for w in z["werte"].values()):
                fehler.append(f"Tabelle {t['id']} Zeile {i}: verified=true, aber leere Werte")

    # Ausdrücke & Typen & Einheiten-Dimensionen
    def pruefe_ebene(ke, var_id, ziel_ebene, ort):
        """Prüft, dass keine Katalogvariable einer echten Kind-Ebene referenziert wird
        (verteiler und rcd sind gleichrangig, siehe EBENEN_RANG)."""
        if ke is None or ziel_ebene not in EBENEN_RANG:
            return
        if ke.get("rolle") == "abgeleitet" or var_id.startswith("wirksam."):
            return
        ve = ke.get("ebene")
        if ve in EBENEN_RANG and EBENEN_RANG[ve] > EBENEN_RANG[ziel_ebene]:
            fehler.append(
                f"{ort}: Variable {var_id} (Ebene {ve}) auf höherer Ebene {ziel_ebene} nicht auflösbar"
            )

    def formel_katalog_refs(fid, besucht=None):
        """Sammelt transitiv alle Katalog-IDs einer Formel (inkl. Unterformeln)."""
        if besucht is None:
            besucht = set()
        if fid in besucht or fid not in formeln:
            return []
        besucht.add(fid)
        refs = []
        for var in formeln[fid]["berechnung"]["variablen"]:
            if var["herkunft"] == "katalog":
                refs.append(var["ref"])
            elif var["herkunft"] == "formel":
                refs.extend(formel_katalog_refs(var["ref"], besucht))
        return refs

    def variablen_typ(var, ort):
        """Statischer Typ einer deklarierten Variable (für die Typprüfung im Parser)."""
        if var["herkunft"] in ("parameter", "formel"):
            return "zahl"  # Parameter sind Zahlen; formel-Verweise müssen ergebnisTyp 'zahl' haben
        e = katalog_eintrag(var["ref"], ort) if KATALOG_ID_RE.fullmatch(var["ref"]) else None
        if not KATALOG_ID_RE.fullmatch(var["ref"]):
            fehler.append(f"{ort}: Variable {var['name']}: ref {var['ref']!r} ist keine Katalog-ID")
        if e is not None:
            ke = e.get("einheit")
            if e.get("datentyp") == "code_liste":
                fehler.append(
                    f"{ort}: Katalogfeld {var['ref']} ist Mehrfachauswahl (code_liste) und nur in anwendbarWenn (in/nicht_in/vorhanden/fehlt) zulässig"
                )
                return "unbekannt"
            if e.get("datentyp") == "zahl":
                if var["einheit"] is None or not gleiche_dimension(ke, var["einheit"]):
                    fehler.append(
                        f"{ort}: dimensionsfremde Einheit {var['einheit']!r} für Katalogfeld {var['ref']} ({ke!r})"
                    )
                elif ke != var["einheit"]:
                    warnungen.append(
                        f"{ort}: Einheit {var['einheit']} ≠ Katalog-Einheit {ke} – automatische Umrechnung innerhalb derselben Dimension"
                    )
            elif var["einheit"] is not None:
                fehler.append(f"{ort}: Katalogfeld {var['ref']} ist {e.get('datentyp')}, darf keine Einheit haben")
            return KATALOG_TYP.get(e.get("datentyp"), "unbekannt")
        # ohne Katalog: Zahl, wenn eine Einheit deklariert ist; sonst Code-Wert (Text) aus Auswahlliste
        return "zahl" if var["einheit"] is not None else "unbekannt"

    def pruefe_ausdruck(a, ort, erwarte_typ):
        typen = {var["name"]: variablen_typ(var, ort) for var in a["variablen"]}
        try:
            p = Parser(a["ausdruck"], typen).parse()
        except FormelFehler as e:
            fehler.append(f"{ort}: Formelfehler: {e}")
            return
        if erwarte_typ == "bedingung" and p.ergebnis_typ != "bool":
            if p.ergebnis_typ == "unbekannt":
                fehler.append(f"{ort}: ergebnisTyp='bedingung', Ergebnistyp des Ausdrucks aber nicht als Bedingung erkennbar")
            else:
                fehler.append(f"{ort}: ergebnisTyp='bedingung', Ausdruck liefert aber {p.ergebnis_typ}")
        if erwarte_typ == "zahl" and p.ergebnis_typ != "zahl":
            if p.ergebnis_typ == "unbekannt":
                fehler.append(f"{ort}: ergebnisTyp='zahl', Ergebnistyp des Ausdrucks aber nicht als Zahl erkennbar")
            else:
                fehler.append(f"{ort}: ergebnisTyp='zahl', Ausdruck liefert aber {p.ergebnis_typ}")

        deklariert = {}
        for var in a["variablen"]:
            if var["name"] in deklariert:
                fehler.append(f"{ort}: Variable {var['name']} doppelt deklariert")
            deklariert[var["name"]] = var
            if var["herkunft"] == "parameter":
                if var["ref"] not in parameter:
                    fehler.append(f"{ort}: unbekannter Parameter {var['ref']}")
                else:
                    pe = parameter[var["ref"]]["einheit"]
                    if not gleiche_dimension(pe, var["einheit"]):
                        fehler.append(
                            f"{ort}: dimensionsfremde Einheit {var['einheit']!r} für Parameter {var['ref']} ({pe!r})"
                        )
                    elif pe != var["einheit"]:
                        warnungen.append(
                            f"{ort}: Einheit {var['einheit']} ≠ Parameter-Einheit {pe} – automatische Umrechnung innerhalb derselben Dimension"
                        )
            elif var["herkunft"] == "formel":
                f = formeln.get(var["ref"])
                if not f:
                    fehler.append(f"{ort}: unbekannte Formel {var['ref']}")
                elif f["ergebnisTyp"] != "zahl":
                    fehler.append(f"{ort}: Formel {var['ref']} liefert keine Zahl")
                else:
                    fe = f.get("ergebnisEinheit")
                    if not gleiche_dimension(fe, var["einheit"]):
                        fehler.append(
                            f"{ort}: dimensionsfremde Einheit {var['einheit']!r} für Formel {var['ref']} ({fe!r})"
                        )
                    elif fe != var["einheit"]:
                        warnungen.append(
                            f"{ort}: Einheit {var['einheit']} ≠ Formel-Einheit {fe} – automatische Umrechnung innerhalb derselben Dimension"
                        )
        for n in p.namen - set(deklariert):
            fehler.append(f"{ort}: Name {n!r} im Ausdruck, aber nicht in variablen deklariert")
        for n in set(deklariert) - p.namen:
            warnungen.append(f"{ort}: Variable {n!r} deklariert, aber nicht verwendet")
        for fn, args in p.aufrufe:
            if fn != "tabelle":
                continue
            (a1, tid), (a2, spalte) = args[0], args[1]
            if a1 != "text" or a2 != "text":
                fehler.append(f"{ort}: tabelle() braucht Tabellen-ID und Spalte als Text")
                continue
            tid, spalte = tid.strip('"'), spalte.strip('"')
            t = tabellen.get(tid)
            if not t:
                fehler.append(f"{ort}: unbekannte Tabelle {tid}")
                continue
            if spalte not in {s["name"] for s in t["spalten"]}:
                fehler.append(f"{ort}: Tabelle {tid} hat keine Spalte {spalte}")
            if len(args) - 2 != len(t["schluessel"]):
                fehler.append(f"{ort}: tabelle({tid}) braucht {len(t['schluessel'])} Schlüsselwert(e)")
            else:
                for schluessel, (arg_art, arg_wert) in zip(t["schluessel"], args[2:]):
                    if schluessel["typ"] == "zahl" and schluessel.get("einheit") is not None and arg_art == "name" and arg_wert in deklariert:
                        ve = deklariert[arg_wert].get("einheit")
                        se = schluessel["einheit"]
                        if not gleiche_dimension(se, ve):
                            fehler.append(
                                f"{ort}: tabelle({tid}) Schlüssel {schluessel['name']}: dimensionsfremde Einheit {ve!r} für Variable {arg_wert!r} ({se!r})"
                            )
                        elif ve != se:
                            warnungen.append(
                                f"{ort}: tabelle({tid}) Schlüssel {schluessel['name']}: Einheit {ve} ≠ Schlüsseleinheit {se} – automatische Umrechnung innerhalb derselben Dimension"
                            )

    for f in paket["formeln"]:
        pruefe_ausdruck(f["berechnung"], f"Formel {f['id']}", f["ergebnisTyp"])

    def pruefe_bedingung(b, ort, ziel_ebene=None):
        for i, teil in enumerate(b["alle"]):
            ke = None
            if not KATALOG_ID_RE.fullmatch(teil["variable"]):
                fehler.append(f"{ort}: Teilbedingung {i}: Variable {teil['variable']!r} ist keine Katalog-ID")
            else:
                ke = katalog_eintrag(teil["variable"], f"{ort}: Teilbedingung {i}")
                pruefe_ebene(ke, teil["variable"], ziel_ebene, f"{ort}: Teilbedingung {i}")
            op = teil["operator"]
            if op in ("in", "nicht_in"):
                werte = teil.get("werte")
                if not werte:
                    fehler.append(f"{ort}: Teilbedingung {i}: Operator {op!r} erfordert nicht-leere 'werte'")
                elif len(set(map(str, werte))) != len(werte):
                    warnungen.append(f"{ort}: Teilbedingung {i}: Wert doppelt")
                if ke is not None and werte:
                    liste = ke.get("auswahllisteRef")
                    if ke.get("datentyp") in ("code", "code_liste") and liste:
                        if liste not in listen:
                            fehler.append(f"{ort}: Teilbedingung {i}: Auswahlliste {liste} fehlt im Regelpaket")
                        else:
                            for w in werte:
                                if w not in listen[liste]:
                                    fehler.append(f"{ort}: Teilbedingung {i}: Code {w!r} nicht in Auswahlliste {liste}")
            elif op in ("<", "<=", ">", ">="):
                if not isinstance(teil.get("wert"), (int, float)) or isinstance(teil.get("wert"), bool):
                    fehler.append(f"{ort}: Teilbedingung {i}: Operator {op!r} erfordert numerischen 'wert'")
                if ke is not None and ke.get("datentyp") != "zahl":
                    fehler.append(f"{ort}: Teilbedingung {i}: Zahlenvergleich auf {teil['variable']} ({ke.get('datentyp')})")
                if ke is not None and ke.get("datentyp") == "zahl" and teil.get("einheit") not in (None, ke.get("einheit")):
                    if not gleiche_dimension(teil.get("einheit"), ke.get("einheit")):
                        fehler.append(f"{ort}: Teilbedingung {i}: dimensionsfremde Einheit {teil.get('einheit')!r}")
            elif op in ("vorhanden", "fehlt"):
                if "werte" in teil or "wert" in teil:
                    fehler.append(f"{ort}: Teilbedingung {i}: Operator {op!r} erlaubt weder 'wert' noch 'werte'")

    for r in paket["pruefregeln"]:
        if r["anwendbarWenn"]:
            pruefe_bedingung(r["anwendbarWenn"], f"Prüfregel {r['id']} anwendbarWenn", ziel_ebene=r["ebene"])
        if r.get("messgroesse"):
            if not KATALOG_ID_RE.fullmatch(r["messgroesse"]):
                fehler.append(f"Prüfregel {r['id']}: messgroesse {r['messgroesse']!r} ist keine Katalog-ID")
            else:
                ke = katalog_eintrag(r["messgroesse"], f"Prüfregel {r['id']} messgroesse")
                pruefe_ebene(ke, r["messgroesse"], r["ebene"], f"Prüfregel {r['id']} messgroesse")
                # 'abgeleitet' = vererbter Messwert (wirksam.*), z. B. der für ein RCD geltende Erdungswiderstand
                if ke is not None and ke.get("rolle") not in ("messwert", "abgeleitet"):
                    fehler.append(f"Prüfregel {r['id']}: messgroesse {r['messgroesse']} ist kein Messwert ({ke.get('rolle')})")
        ersatz = r.get("ersatzverfahrenFuer")
        if ersatz:
            if ersatz == r["id"]:
                fehler.append(f"Prüfregel {r['id']}: ersatzverfahrenFuer darf nicht auf sich selbst verweisen")
            elif ersatz not in pruefregeln:
                fehler.append(f"Prüfregel {r['id']}: unbekanntes ersatzverfahrenFuer {ersatz}")
        f = formeln.get(r["formelId"])
        if not f:
            fehler.append(f"Prüfregel {r['id']}: unbekannte Formel {r['formelId']}")
        elif f["ergebnisTyp"] != "bedingung":
            fehler.append(f"Prüfregel {r['id']}: Formel {r['formelId']} ist keine Bedingung")
        elif kvars is not None:
            for ref in formel_katalog_refs(r["formelId"]):
                pruefe_ebene(kvars.get(ref), ref, r["ebene"], f"Prüfregel {r['id']} Formel {r['formelId']}")
        gesehene_schemata = set()
        for mv in r["beiNichtErfuellt"]["mangelklasseVorschlaege"]:
            sid, code = mv["mangelschemaId"], mv["klasseCode"]
            if sid in gesehene_schemata:
                fehler.append(f"Prüfregel {r['id']}: doppelter Mängelklassen-Vorschlag für Schema {sid}")
            gesehene_schemata.add(sid)
            if sid not in schemata or code not in schemata[sid]:
                fehler.append(f"Prüfregel {r['id']}: Mängelklasse {mv} existiert nicht")
        for rr in paket["rechtsrahmen"]:
            if rr["mangelschemaId"] in schemata and rr["mangelschemaId"] not in gesehene_schemata:
                warnungen.append(
                    f"Prüfregel {r['id']}: kein Mängelklassen-Vorschlag für Rechtsrahmen {rr['id']} (Schema {rr['mangelschemaId']})"
                )

    for pl in paket["plausibilitaet"]:
        ke = katalog_eintrag(pl["katalogVariable"], f"Plausibilität {pl['id']}")
        if pl["anwendbarWenn"]:
            pruefe_bedingung(
                pl["anwendbarWenn"],
                f"Plausibilität {pl['id']}",
                ziel_ebene=ke.get("ebene") if ke is not None else None,
            )
        if ke is not None:
            if ke.get("datentyp") != "zahl":
                fehler.append(f"Plausibilität {pl['id']}: {pl['katalogVariable']} ist keine Zahl")
            elif not gleiche_dimension(pl["einheit"], ke.get("einheit")):
                fehler.append(f"Plausibilität {pl['id']}: dimensionsfremde Einheit {pl['einheit']!r} ({ke.get('einheit')!r})")
    for cl in paket["checklisten"]:
        cl_ebene = cl.get("ebene")
        if cl_ebene not in CHECKLISTEN_EBENEN:
            fehler.append(f"Checkliste {cl['id']}: ebene muss eine von {CHECKLISTEN_EBENEN} sein, gefunden {cl_ebene!r}")
        if cl["anwendbarWenn"]:
            pruefe_bedingung(cl["anwendbarWenn"], f"Checkliste {cl['id']}", ziel_ebene=cl_ebene)
        for g in cl["gruppen"]:
            for pt in g["punkte"]:
                if pt["anwendbarWenn"]:
                    pruefe_bedingung(pt["anwendbarWenn"], f"Prüfpunkt {pt['id']}", ziel_ebene=cl_ebene)

    # Zyklen zwischen Formeln
    def kanten(fid):
        return [
            v["ref"]
            for v in formeln[fid]["berechnung"]["variablen"]
            if v["herkunft"] == "formel" and v["ref"] in formeln
        ]

    zustand = {}

    def dfs(fid, kette):
        zustand[fid] = 1
        for n in kanten(fid):
            if zustand.get(n) == 1:
                fehler.append(f"Zyklus zwischen Formeln: {' → '.join(kette + [n])}")
            elif n not in zustand:
                dfs(n, kette + [n])
        zustand[fid] = 2

    for fid in formeln:
        if fid not in zustand:
            dfs(fid, [fid])

    for s in paket["mangelschemata"]:
        raenge = [k["rang"] for k in s["klassen"]]
        if len(set(k["code"] for k in s["klassen"])) != len(s["klassen"]):
            fehler.append(f"Mängelschema {s['id']}: Code doppelt")
        if len(set(raenge)) != len(raenge):
            fehler.append(f"Mängelschema {s['id']}: Rang doppelt")
    for rr in paket["rechtsrahmen"]:
        for q in rr["quellenIds"]:
            if q not in quellen:
                fehler.append(f"Rechtsrahmen {rr['id']}: unbekannte Quelle {q}")
        if rr["mangelschemaId"] not in schemata:
            fehler.append(f"Rechtsrahmen {rr['id']}: unbekanntes Mängelschema")
        pid = rr["prueffristRichtwertParameterId"]
        if pid and (pid not in parameter or parameter[pid]["einheit"] not in ("Monate", "Jahre")):
            fehler.append(f"Rechtsrahmen {rr['id']}: Prüffrist-Parameter fehlt oder Einheit nicht Monate/Jahre")
        for pv in rr.get("prueffristVorschlaege") or []:
            pruefe_bedingung(
                pv["anwendbarWenn"],
                f"Rechtsrahmen {rr['id']} Prüffristvorschlag {pv['id']}",
                ziel_ebene="verteiler",
            )
            fpid = pv["fristParameterId"]
            if fpid not in parameter or parameter[fpid]["einheit"] not in ("Monate", "Jahre"):
                fehler.append(
                    f"Rechtsrahmen {rr['id']} Prüffristvorschlag {pv['id']}: Parameter {fpid} fehlt oder Einheit nicht Monate/Jahre"
                )
        for tb in rr["pdfHinweisTextbausteinIds"]:
            if tb not in bausteine:
                fehler.append(f"Rechtsrahmen {rr['id']}: unbekannter Textbaustein {tb}")

    offen = sum(1 for _, n, _ in nachweise if not n["verified"])
    if offen == 0 and TODO_RE.search(meta.get("autor") or ""):
        fehler.append("Paket: Alle Nachweise sind verifiziert, aber paket.autor enthält noch TODO")
    return fehler, warnungen, paket, len(nachweise), offen


if __name__ == "__main__":
    argv = sys.argv[1:]
    katalog_pfad = None
    if "--katalog" in argv:
        i = argv.index("--katalog")
        if i + 1 >= len(argv):
            sys.exit("--katalog erwartet einen Dateipfad")
        katalog_pfad = argv[i + 1]
        del argv[i:i + 2]
    if len(argv) != 2:
        sys.exit(__doc__)
    fehler, warnungen, paket, gesamt, offen = pruefe(argv[0], argv[1], katalog_pfad)
    for f in fehler:
        print("FEHLER   ", f)
    for w in warnungen:
        print("WARNUNG  ", w)
    if fehler:
        print(f"\nImport abgelehnt: {len(fehler)} Fehler.")
        sys.exit(1)
    print(f"\nPaket {paket['paket']['id']} rulesVersion {paket['paket']['rulesVersion']}: gültig.")
    print(f"Nachweise: {gesamt}, davon unverifiziert: {offen}")
    print("Modus:", "PRODUKTIV MÖGLICH (nach In-App-Freigabe)" if offen == 0 else "ENTWURF – Finalisierung gesperrt")
    print("SHA-256 (RFC 8785 JCS):", kanonischer_hash(paket))
