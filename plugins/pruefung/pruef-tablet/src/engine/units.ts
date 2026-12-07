/**
 * Physical units, dimensions, and exact intra-dimension conversions.
 * Matches DIMENSIONEN in pruefe_regelpaket_v1.2.py and UnitSystem.java.
 */

interface UnitDef {
  dimension: string;
  toBaseFactor: number;
}

const UNITS: Record<string, UnitDef> = {
  '1': { dimension: 'dimensionslos', toBaseFactor: 1.0 },
  Prozent: { dimension: 'prozent', toBaseFactor: 1.0 },

  // Resistance (base: Ohm)
  mOhm: { dimension: 'widerstand', toBaseFactor: 1e-3 },
  Ohm: { dimension: 'widerstand', toBaseFactor: 1.0 },
  kOhm: { dimension: 'widerstand', toBaseFactor: 1e3 },
  MOhm: { dimension: 'widerstand', toBaseFactor: 1e6 },
  GOhm: { dimension: 'widerstand', toBaseFactor: 1e9 },

  // Voltage (base: V)
  mV: { dimension: 'spannung', toBaseFactor: 1e-3 },
  V: { dimension: 'spannung', toBaseFactor: 1.0 },

  // Current (base: A)
  mA: { dimension: 'strom', toBaseFactor: 1e-3 },
  A: { dimension: 'strom', toBaseFactor: 1.0 },
  kA: { dimension: 'strom', toBaseFactor: 1e3 },

  // Time (base: s)
  ms: { dimension: 'zeit', toBaseFactor: 1e-3 },
  s: { dimension: 'zeit', toBaseFactor: 1.0 },

  // Frequency
  Hz: { dimension: 'frequenz', toBaseFactor: 1.0 },

  // Temperatures (separate dimensions per spec 2.2)
  Grad_C: { dimension: 'temperatur', toBaseFactor: 1.0 },
  K: { dimension: 'temperaturdifferenz', toBaseFactor: 1.0 },

  // Geometry
  mm2: { dimension: 'querschnitt', toBaseFactor: 1.0 },
  m: { dimension: 'laenge', toBaseFactor: 1.0 },

  // Duration (base: Monate)
  Monate: { dimension: 'dauer', toBaseFactor: 1.0 },
  Jahre: { dimension: 'dauer', toBaseFactor: 12.0 },
};

export function isKnownUnit(unit: string | null | undefined): boolean {
  return unit != null && Object.prototype.hasOwnProperty.call(UNITS, unit);
}

export function dimensionOf(unit: string | null | undefined): string | null {
  if (!unit) return null;
  return UNITS[unit]?.dimension ?? null;
}

export function sameDimension(u1: string | null | undefined, u2: string | null | undefined): boolean {
  if (!u1 && !u2) return true;
  if (!u1 || !u2) return false;
  const d1 = UNITS[u1];
  const d2 = UNITS[u2];
  return Boolean(d1 && d2 && d1.dimension === d2.dimension);
}

export function convertUnit(
  value: number,
  fromUnit: string | null | undefined,
  toUnit: string | null | undefined,
): number {
  if (!fromUnit && !toUnit) return value;
  if (fromUnit && fromUnit === toUnit) return value;
  const from = fromUnit ? UNITS[fromUnit] : undefined;
  const to = toUnit ? UNITS[toUnit] : undefined;
  if (!from || !to) {
    throw new Error(`Unbekannte Einheit in Umrechnung: ${String(fromUnit)} -> ${String(toUnit)}`);
  }
  if (from.dimension !== to.dimension) {
    throw new Error(
      `Inkompatible Dimensionen: ${fromUnit} (${from.dimension}) -> ${toUnit} (${to.dimension})`,
    );
  }
  return value * (from.toBaseFactor / to.toBaseFactor);
}
