/**
 * Strict I-JSON parser + RFC 8785 JSON Canonicalization Scheme (JCS) + SHA-256.
 * Exact byte-for-byte parity with JcsCanonicalizer.java and pruefe_regelpaket_v1.2.py.
 */

const MAX_SAFE_INT = 9007199254740991n; // 2^53 - 1
const MIN_SAFE_INT = -9007199254740991n;

export class IJsonError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'IJsonError';
  }
}

/**
 * Strict recursive-descent I-JSON parser that rejects:
 * - Duplicate object keys at any depth
 * - Non-finite numbers (NaN, Infinity, -Infinity)
 * - Integer literals outside [-(2^53 - 1), 2^53 - 1]
 * - Lone UTF-16 surrogates in strings
 */
export function parseStrictIJson(input: string): unknown {
  let pos = 0;
  const len = input.length;

  function skipWs(): void {
    while (pos < len) {
      const ch = input.charCodeAt(pos);
      if (ch === 0x20 || ch === 0x09 || ch === 0x0a || ch === 0x0d) {
        pos++;
      } else {
        break;
      }
    }
  }

  function parseValue(): unknown {
    skipWs();
    if (pos >= len) {
      throw new IJsonError('Unerwartetes Ende der JSON-Eingabe');
    }
    const ch = input[pos];
    if (ch === '{') return parseObject();
    if (ch === '[') return parseArray();
    if (ch === '"') return parseString();
    if (ch === 't') {
      if (input.startsWith('true', pos)) {
        pos += 4;
        return true;
      }
      throw new IJsonError(`Ungültiges Literal bei Position ${pos}`);
    }
    if (ch === 'f') {
      if (input.startsWith('false', pos)) {
        pos += 5;
        return false;
      }
      throw new IJsonError(`Ungültiges Literal bei Position ${pos}`);
    }
    if (ch === 'n') {
      if (input.startsWith('null', pos)) {
        pos += 4;
        return null;
      }
      throw new IJsonError(`Ungültiges Literal bei Position ${pos}`);
    }
    if (ch === '-' || (ch >= '0' && ch <= '9')) {
      return parseNumber();
    }
    throw new IJsonError(`Unerwartetes Zeichen '${ch}' bei Position ${pos}`);
  }

  function parseObject(): Record<string, unknown> {
    pos++; // '{'
    skipWs();
    const obj: Record<string, unknown> = Object.create(null);
    const seen = new Set<string>();
    if (pos < len && input[pos] === '}') {
      pos++;
      return obj;
    }
    while (true) {
      skipWs();
      if (pos >= len || input[pos] !== '"') {
        throw new IJsonError(`Objektschlüssel erwartet bei Position ${pos}`);
      }
      const key = parseString();
      if (seen.has(key)) {
        throw new IJsonError(`Doppelter JSON-Schlüssel (I-JSON-Verstoß): ${key}`);
      }
      seen.add(key);
      skipWs();
      if (pos >= len || input[pos] !== ':') {
        throw new IJsonError(`':' erwartet bei Position ${pos}`);
      }
      pos++;
      const val = parseValue();
      obj[key] = val;
      skipWs();
      if (pos < len && input[pos] === ',') {
        pos++;
        continue;
      }
      if (pos < len && input[pos] === '}') {
        pos++;
        return obj;
      }
      throw new IJsonError(`',' oder '}' erwartet bei Position ${pos}`);
    }
  }

  function parseArray(): unknown[] {
    pos++; // '['
    skipWs();
    const arr: unknown[] = [];
    if (pos < len && input[pos] === ']') {
      pos++;
      return arr;
    }
    while (true) {
      arr.push(parseValue());
      skipWs();
      if (pos < len && input[pos] === ',') {
        pos++;
        continue;
      }
      if (pos < len && input[pos] === ']') {
        pos++;
        return arr;
      }
      throw new IJsonError(`',' oder ']' erwartet bei Position ${pos}`);
    }
  }

  function parseString(): string {
    pos++; // opening '"'
    let out = '';
    while (pos < len) {
      const ch = input[pos++];
      if (ch === '"') {
        return out;
      }
      const code = ch.charCodeAt(0);
      if (code < 0x20) {
        throw new IJsonError(`Unmaskiertes Steuerzeichen in String bei Position ${pos - 1}`);
      }
      if (ch === '\\') {
        if (pos >= len) throw new IJsonError('Unvollständige Escape-Sequenz');
        const esc = input[pos++];
        switch (esc) {
          case '"': out += '"'; break;
          case '\\': out += '\\'; break;
          case '/': out += '/'; break;
          case 'b': out += '\b'; break;
          case 'f': out += '\f'; break;
          case 'n': out += '\n'; break;
          case 'r': out += '\r'; break;
          case 't': out += '\t'; break;
          case 'u': {
            const hex = input.slice(pos, pos + 4);
            if (!/^[0-9a-fA-F]{4}$/.test(hex)) {
              throw new IJsonError(`Ungültige Unicode-Escape-Sequenz \\u${hex}`);
            }
            pos += 4;
            const cu = parseInt(hex, 16);
            if (cu >= 0xd800 && cu <= 0xdbff) {
              // High surrogate must be followed by low surrogate
              if (input.slice(pos, pos + 2) !== '\\u') {
                throw new IJsonError('Isolierter High-Surrogate in JSON-String');
              }
              const lowHex = input.slice(pos + 2, pos + 6);
              if (!/^[0-9a-fA-F]{4}$/.test(lowHex)) {
                throw new IJsonError('Ungültiger Low-Surrogate');
              }
              const low = parseInt(lowHex, 16);
              if (low < 0xdc00 || low > 0xdfff) {
                throw new IJsonError('Isolierter High-Surrogate in JSON-String');
              }
              pos += 6;
              out += String.fromCharCode(cu, low);
            } else if (cu >= 0xdc00 && cu <= 0xdfff) {
              throw new IJsonError('Isolierter Low-Surrogate in JSON-String');
            } else {
              out += String.fromCharCode(cu);
            }
            break;
          }
          default:
            throw new IJsonError(`Ungültige Escape-Sequenz \\${esc}`);
        }
      } else {
        out += ch;
      }
    }
    throw new IJsonError('Nicht geschlossener JSON-String');
  }

  function parseNumber(): number {
    const start = pos;
    if (input[pos] === '-') pos++;
    if (pos >= len) throw new IJsonError('Ungültige Zahl');
    if (input[pos] === '0') {
      pos++;
    } else if (input[pos] >= '1' && input[pos] <= '9') {
      while (pos < len && input[pos] >= '0' && input[pos] <= '9') pos++;
    } else {
      throw new IJsonError(`Ungültige Zahl bei Position ${start}`);
    }
    let isFloat = false;
    if (pos < len && input[pos] === '.') {
      isFloat = true;
      pos++;
      if (pos >= len || input[pos] < '0' || input[pos] > '9') {
        throw new IJsonError(`Ungültiger Dezimalteil bei Position ${start}`);
      }
      while (pos < len && input[pos] >= '0' && input[pos] <= '9') pos++;
    }
    if (pos < len && (input[pos] === 'e' || input[pos] === 'E')) {
      isFloat = true;
      pos++;
      if (pos < len && (input[pos] === '+' || input[pos] === '-')) pos++;
      if (pos >= len || input[pos] < '0' || input[pos] > '9') {
        throw new IJsonError(`Ungültiger Exponent bei Position ${start}`);
      }
      while (pos < len && input[pos] >= '0' && input[pos] <= '9') pos++;
    }
    const raw = input.slice(start, pos);
    if (!isFloat) {
      const bi = BigInt(raw);
      if (bi > MAX_SAFE_INT || bi < MIN_SAFE_INT) {
        throw new IJsonError(`Ganzzahl außerhalb des I-JSON-Bereichs (±(2^53-1)): ${raw}`);
      }
    }
    const num = Number(raw);
    if (!Number.isFinite(num)) {
      throw new IJsonError(`Nicht-endliche Zahl (I-JSON-Verstoß): ${raw}`);
    }
    return num;
  }

  const root = parseValue();
  skipWs();
  if (pos !== len) {
    throw new IJsonError(`Unerwartete Zeichen nach JSON-Ende bei Position ${pos}`);
  }
  return root;
}

/**
 * Compares two strings strictly by UTF-16 code unit order (RFC 8785 §3.2.3).
 * JavaScript's `<` / `>` string comparison already compares by UTF-16 code units.
 */
function compareUtf16(a: string, b: string): number {
  const minLen = Math.min(a.length, b.length);
  for (let i = 0; i < minLen; i++) {
    const diff = a.charCodeAt(i) - b.charCodeAt(i);
    if (diff !== 0) return diff;
  }
  return a.length - b.length;
}

function escapeJcsString(s: string): string {
  let out = '"';
  for (let i = 0; i < s.length; i++) {
    const code = s.charCodeAt(i);
    switch (code) {
      case 0x22: out += '\\"'; break;
      case 0x5c: out += '\\\\'; break;
      case 0x08: out += '\\b'; break;
      case 0x0c: out += '\\f'; break;
      case 0x0a: out += '\\n'; break;
      case 0x0d: out += '\\r'; break;
      case 0x09: out += '\\t'; break;
      default:
        if (code < 0x20) {
          out += '\\u' + code.toString(16).padStart(4, '0');
        } else {
          out += s[i];
        }
    }
  }
  out += '"';
  return out;
}

/**
 * RFC 8785 §3.2.2.3 number serialization (ECMAScript Number.prototype.toString).
 */
function serializeJcsNumber(n: number): string {
  if (!Number.isFinite(n)) {
    throw new IJsonError(`Nicht-endliche Zahl in JCS unzulässig: ${n}`);
  }
  if (Object.is(n, -0) || n === 0) {
    return '0';
  }
  // ECMAScript ES2015+ Number.toString() IS the normative RFC 8785 algorithm!
  return n.toString();
}

function serializeJcsValue(val: unknown, isRoot: boolean, stripRootSchema: boolean): string {
  if (val === null) return 'null';
  if (typeof val === 'boolean') return val ? 'true' : 'false';
  if (typeof val === 'number') return serializeJcsNumber(val);
  if (typeof val === 'string') return escapeJcsString(val);
  if (Array.isArray(val)) {
    return '[' + val.map((item) => serializeJcsValue(item, false, false)).join(',') + ']';
  }
  if (typeof val === 'object') {
    const rec = val as Record<string, unknown>;
    const keys = Object.keys(rec)
      .filter((k) => !(isRoot && stripRootSchema && k === '$schema'))
      .sort(compareUtf16);
    const parts = keys.map(
      (k) => `${escapeJcsString(k)}:${serializeJcsValue(rec[k], false, false)}`,
    );
    return `{${parts.join(',')}}`;
  }
  throw new IJsonError(`Nicht unterstützter Werttyp in JCS: ${typeof val}`);
}

export function canonicalizeJson(jsonString: string, stripRootSchema = true): string {
  const parsed = parseStrictIJson(jsonString);
  return serializeJcsValue(parsed, true, stripRootSchema);
}

export function canonicalizeObject(obj: unknown, stripRootSchema = true): string {
  return serializeJcsValue(obj, true, stripRootSchema);
}

export async function sha256Hex(text: string): Promise<string> {
  const bytes = new TextEncoder().encode(text);
  // Works in both browser WebCrypto and Node 22 globalThis.crypto.subtle
  const hashBuf = await globalThis.crypto.subtle.digest('SHA-256', bytes);
  return Array.from(new Uint8Array(hashBuf))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

export async function canonicalSha256Hex(jsonString: string, stripRootSchema = true): Promise<string> {
  return sha256Hex(canonicalizeJson(jsonString, stripRootSchema));
}
