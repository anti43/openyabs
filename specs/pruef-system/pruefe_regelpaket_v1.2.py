"""Referenz-Prüfer für Regelpakete (Format 1.2).

Prüft: JSON-Schema (falls jsonschema installiert), eindeutige IDs, alle Querverweise,
Formelsyntax & Ergebnistyp, Einheiten-Dimensionen, Tabellenaufrufe, Zyklen zwischen
Formeln, Ersatzverfahren, Verifizierungsstand (inkl. TODO-/Leerwert-Sperren),
und RFC-8785-konformen SHA-256 (JCS, ohne $schema).

Dient als ausführbare Spezifikation für den Java-Importer im yabs-Plugin
(sowie den Bedingungs-/Formel-Parser der Tablet-App).

Aufruf: python3 -I pruefe_regelpaket_v1.2.py <schema.json> <paket.json>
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
TODO_RE = re.compile(r"todo", re.IGNORECASE)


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
    """Rekursiver Abstieg mit einfacher statischer Typ-Inferenz ('bool' | 'zahl' | 'text' | 'unbekannt')."""

    def __init__(self, text):
        self.t = tokenize(text)
        self.i = 0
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

    def parse(self):
        self.ergebnis_typ = self.oder()
        if self.i != len(self.t):
            raise FormelFehler(f"überzähliges Element: {self.peek()[1]!r}")
        return self

    def oder(self):
        t = self.und()
        while self.peek()[1] == "oder":
            self.nimm()
            self.und()
            t = "bool"
        return t

    def und(self):
        t = self.nicht()
        while self.peek()[1] == "und":
            self.nimm()
            self.nicht()
            t = "bool"
        return t

    def nicht(self):
        if self.peek()[1] == "nicht":
            self.nimm()
            self.nicht()
            return "bool"
        return self.vergleich()

    def vergleich(self):
        t = self.summe()
        w = self.peek()[1]
        if w in ("<", "<=", ">", ">=", "==", "!="):
            self.nimm()
            self.summe()
            return "bool"
        if w == "in":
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
            self.nimm()
            self.produkt()
            t = "zahl"
        return t

    def produkt(self):
        t = self.potenz()
        while self.peek()[1] in ("*", "/"):
            self.nimm()
            self.potenz()
            t = "zahl"
        return t

    def potenz(self):
        t = self.unaer()
        if self.peek()[1] == "^":
            self.nimm()
            self.potenz()
            return "zahl"
        return t

    def unaer(self):
        if self.peek()[1] == "-":
            self.nimm()
            self.unaer()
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
                    return "bool"
                if w == "wenn":
                    if arg_typen[1] == arg_typen[2]:
                        return arg_typen[1]
                    return "unbekannt"
                return "zahl"
            self.namen.add(w)
            return "unbekannt"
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
        return str(val)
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
def pruefe(schema_pfad, paket_pfad):
    fehler, warnungen = [], []
    with open(schema_pfad, encoding="utf-8") as f:
        schema = json.load(f)
    with open(paket_pfad, encoding="utf-8") as f:
        paket = json.load(f)

    if jsonschema is not None:
        v = jsonschema.Draft202012Validator(schema, format_checker=jsonschema.FormatChecker())
        for e in sorted(v.iter_errors(paket), key=lambda e: list(e.absolute_path)):
            pfad = "/".join(str(p) for p in e.absolute_path)
            fehler.append(f"Schema: /{pfad}: {e.message}")
        if fehler:
            return fehler, warnungen, paket, 0, 0
    else:
        warnungen.append("Python-Paket 'jsonschema' nicht installiert – JSON-Schema-Prüfung übersprungen, nur Fachlogik geprüft.")

    # Grundprüfung Paket-Metadaten
    meta = paket["paket"]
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

    # TODO-Prüfung auf verifizierten Fachfeldern
    for b in paket["begriffe"]:
        if b["nachweis"]["verified"] and TODO_RE.search(b.get("erlaeuterung") or ""):
            fehler.append(f"Begriff {b['id']}: verified=true, aber erlaeuterung enthält TODO")
    for s in paket["mangelschemata"]:
        if s["nachweis"]["verified"] and TODO_RE.search(s.get("bezeichnung") or ""):
            fehler.append(f"Mängelschema {s['id']}: verified=true, aber bezeichnung enthält TODO")
        for k in s["klassen"]:
            if k["nachweis"]["verified"] and (
                TODO_RE.search(k.get("bezeichnung") or "") or TODO_RE.search(k.get("konsequenz") or "")
            ):
                fehler.append(f"Mängelklasse {s['id']}/{k['code']}: verified=true, aber TODO in bezeichnung/konsequenz")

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
    def pruefe_ausdruck(a, ort, erwarte_typ):
        try:
            p = Parser(a["ausdruck"]).parse()
        except FormelFehler as e:
            fehler.append(f"{ort}: Formelfehler: {e}")
            return
        if erwarte_typ == "bedingung" and p.ergebnis_typ in ("zahl", "text"):
            fehler.append(f"{ort}: ergebnisTyp='bedingung', Ausdruck liefert aber {p.ergebnis_typ}")
        if erwarte_typ == "zahl" and p.ergebnis_typ in ("bool", "text"):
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

    for f in paket["formeln"]:
        pruefe_ausdruck(f["berechnung"], f"Formel {f['id']}", f["ergebnisTyp"])

    def pruefe_bedingung(b, ort):
        for i, teil in enumerate(b["alle"]):
            if not re.fullmatch(r"[a-z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+", teil["variable"]):
                fehler.append(f"{ort}: Teilbedingung {i}: Variable {teil['variable']!r} ist keine Katalog-ID")
            op = teil["operator"]
            if op in ("in", "nicht_in"):
                werte = teil.get("werte")
                if not werte:
                    fehler.append(f"{ort}: Teilbedingung {i}: Operator {op!r} erfordert nicht-leere 'werte'")
                elif len(set(map(str, werte))) != len(werte):
                    warnungen.append(f"{ort}: Teilbedingung {i}: Wert doppelt")
            elif op in ("<", "<=", ">", ">="):
                if not isinstance(teil.get("wert"), (int, float)) or isinstance(teil.get("wert"), bool):
                    fehler.append(f"{ort}: Teilbedingung {i}: Operator {op!r} erfordert numerischen 'wert'")
            elif op in ("vorhanden", "fehlt"):
                if "werte" in teil or "wert" in teil:
                    fehler.append(f"{ort}: Teilbedingung {i}: Operator {op!r} erlaubt weder 'wert' noch 'werte'")

    for r in paket["pruefregeln"]:
        if r["anwendbarWenn"]:
            pruefe_bedingung(r["anwendbarWenn"], f"Prüfregel {r['id']} anwendbarWenn")
        if r.get("messgroesse") and not re.fullmatch(r"[a-z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+", r["messgroesse"]):
            fehler.append(f"Prüfregel {r['id']}: messgroesse {r['messgroesse']!r} ist keine Katalog-ID")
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
        gesehene_schemata = set()
        for mv in r["beiNichtErfuellt"]["mangelklasseVorschlaege"]:
            sid, code = mv["mangelschemaId"], mv["klasseCode"]
            if sid in gesehene_schemata:
                fehler.append(f"Prüfregel {r['id']}: doppelter Mängelklassen-Vorschlag für Schema {sid}")
            gesehene_schemata.add(sid)
            if sid not in schemata or code not in schemata[sid]:
                fehler.append(f"Prüfregel {r['id']}: Mängelklasse {mv} existiert nicht")

    for pl in paket["plausibilitaet"]:
        if pl["anwendbarWenn"]:
            pruefe_bedingung(pl["anwendbarWenn"], f"Plausibilität {pl['id']}")
    for cl in paket["checklisten"]:
        if cl["anwendbarWenn"]:
            pruefe_bedingung(cl["anwendbarWenn"], f"Checkliste {cl['id']}")
        for g in cl["gruppen"]:
            for pt in g["punkte"]:
                if pt["anwendbarWenn"]:
                    pruefe_bedingung(pt["anwendbarWenn"], f"Prüfpunkt {pt['id']}")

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
        for tb in rr["pdfHinweisTextbausteinIds"]:
            if tb not in bausteine:
                fehler.append(f"Rechtsrahmen {rr['id']}: unbekannter Textbaustein {tb}")

    offen = sum(1 for _, n, _ in nachweise if not n["verified"])
    if offen == 0 and TODO_RE.search(meta.get("autor") or ""):
        fehler.append("Paket: Alle Nachweise sind verifiziert, aber paket.autor enthält noch TODO")
    return fehler, warnungen, paket, len(nachweise), offen


if __name__ == "__main__":
    fehler, warnungen, paket, gesamt, offen = pruefe(sys.argv[1], sys.argv[2])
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
