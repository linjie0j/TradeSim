"""Independent review oracle for the Phase 6.1 proposal. No database writes."""
from fractions import Fraction

SCALE = 10**12
MAX_UNITS = 10**24 - 1
SPAN = 86_400_000_000


def stored_units(value):
    units, remainder = divmod(abs(value.numerator) * SCALE, value.denominator)
    units += 2 * remainder >= value.denominator
    if units > MAX_UNITS:
        return None
    return -units if value < 0 else units


def dietz(start, end, flows):
    start, end = Fraction(start), Fraction(end)
    denominator = start + sum(Fraction(amount) * Fraction(SPAN - time, SPAN)
                              for time, amount in flows)
    if start <= 0 or denominator <= 0:
        return None
    return (end - start - sum(Fraction(amount) for _, amount in flows)) / denominator


def compound(previous, daily):
    return (1 + Fraction(previous, SCALE)) * (1 + Fraction(daily, SCALE)) - 1


def main():
    maximum = Fraction(MAX_UNITS, SCALE)
    for direction in (-1, 1):
        assert stored_units(direction * maximum) == direction * MAX_UNITS
        assert stored_units(direction * (maximum + Fraction(49, SCALE * 100))) == direction * MAX_UNITS
        assert stored_units(direction * (maximum + Fraction(1, 2 * SCALE))) is None
        assert stored_units(direction * (maximum + 1)) is None
        assert stored_units(compound(direction * MAX_UNITS, SCALE // 10)) is None
        assert stored_units(Fraction(1, 10)) == SCALE // 10
    case = dietz("0.01", 1, [(1, "-0.01")])
    assert case == 8_640_000_000_000 and stored_units(case) is None
    assert dietz(100, 0, [(SPAN // 2, -200)]) is None
    assert dietz(100, 0, [(SPAN // 2, -300)]) is None
    assert stored_units(dietz(100, 0, [(SPAN, 10)])) == -1_100_000_000_000
    print("Exact rational cases passed. Microsecond fixture ratio:", case)


if __name__ == "__main__":
    main()
