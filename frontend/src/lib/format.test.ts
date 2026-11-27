import { describe, expect, it } from 'vitest';
import { formatInr, groupIndian } from './format';

describe('formatInr', () => {
  it('uses Indian digit grouping without float conversion', () => {
    expect(formatInr('125000.00')).toBe('₹1,25,000.00');
    expect(formatInr('8750100')).toBe('₹87,50,100.00');
    expect(formatInr('2500.5')).toBe('₹2,500.50');
    expect(formatInr('999')).toBe('₹999.00');
    expect(formatInr('-15000.00')).toBe('-₹15,000.00');
  });

  it('keeps precision for large values', () => {
    expect(formatInr('99999999999999999.99')).toBe('₹99,99,99,99,99,99,99,999.99');
  });

  it('shows a dash for missing values and passes through unexpected input', () => {
    expect(formatInr(null)).toBe('—');
    expect(formatInr('abc')).toBe('abc');
  });

  it('groups digits', () => {
    expect(groupIndian('1234567')).toBe('12,34,567');
  });
});
