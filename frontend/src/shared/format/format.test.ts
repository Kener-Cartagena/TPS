import { describe, expect, it } from 'vitest'
import { AMOUNT_PATTERN, formatCountdown, formatMoney, humanize, shortId } from './format'

describe('formatMoney', () => {
  it('formats the decimal string exactly, never through floating point', () => {
    // Intl separates the code with a no-break space.
    expect(formatMoney('1250.50', 'HNL')).toBe('HNL 1,250.50')
    expect(formatMoney('0.10', 'USD')).toBe('$0.10')
    expect(formatMoney('99999999999999999.99', 'USD')).toBe('$99,999,999,999,999,999.99')
  })

  it('shows a dash for a missing amount, and the bare amount without a currency', () => {
    expect(formatMoney(undefined, 'HNL')).toBe('—')
    expect(formatMoney('10.00', undefined)).toBe('10.00')
  })
})

describe('AMOUNT_PATTERN', () => {
  it.each(['1', '0.01', '10.5', '1250.50', '99999999999999999.99'])('accepts %s', (amount) => {
    expect(AMOUNT_PATTERN.test(amount)).toBe(true)
  })

  it.each(['', '0', '0.00', '-5', '1.234', '1,000', 'abc', '1e3', '.5', '123456789012345678'])(
    'refuses %s',
    (amount) => {
      expect(AMOUNT_PATTERN.test(amount)).toBe(false)
    },
  )
})

describe('labels', () => {
  it('turns API constants into words', () => {
    expect(humanize('SYSTEM_ADMIN')).toBe('System admin')
    expect(humanize('SAVINGS')).toBe('Savings')
    expect(humanize(undefined)).toBe('—')
  })

  it('shortens ids and counts down', () => {
    expect(shortId('3f2a9c1e-6b1d-4a57')).toBe('3f2a9c1e')
    expect(formatCountdown(119_001)).toBe('2:00')
    expect(formatCountdown(65_000)).toBe('1:05')
    expect(formatCountdown(0)).toBe('0:00')
  })
})
