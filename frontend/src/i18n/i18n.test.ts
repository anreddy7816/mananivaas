import { describe, expect, it } from 'vitest';
import en from './en-IN.json';
import te from './te-IN.json';

function keys(obj: Record<string, unknown>, prefix = ''): string[] {
  return Object.entries(obj).flatMap(([k, v]) =>
    v && typeof v === 'object' ? keys(v as Record<string, unknown>, `${prefix}${k}.`) : [`${prefix}${k}`],
  );
}

function placeholders(s: string): string[] {
  return [...s.matchAll(/\{\{(\w+)\}\}/g)].map((m) => m[1]).sort();
}

describe('translations', () => {
  it('English and Telugu have exactly the same keys', () => {
    expect(keys(te).sort()).toEqual(keys(en).sort());
  });

  it('every string is non-empty and keeps the same interpolation placeholders', () => {
    const flatEn = Object.fromEntries(keys(en).map((k) => [k, k.split('.').reduce<any>((o, p) => o[p], en)]));
    const flatTe = Object.fromEntries(keys(te).map((k) => [k, k.split('.').reduce<any>((o, p) => o[p], te)]));
    for (const k of Object.keys(flatEn)) {
      expect(flatTe[k], k).toBeTruthy();
      expect(placeholders(flatTe[k]), k).toEqual(placeholders(flatEn[k]));
    }
  });

  it('uses the spec terminology for key Telugu terms', () => {
    expect(te.import.arrears).toContain('బాకీ మొత్తం');
    expect(te.billing.maintenance).toContain('నిర్వహణ రుసుము');
    expect(te.invoice.item.maintenance).toContain('నిర్వహణ రుసుము');
    expect(te.dues.title).toContain('బాకీ మొత్తం');
  });
});
