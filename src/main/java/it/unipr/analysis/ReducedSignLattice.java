package it.unipr.analysis;

import it.unive.lisa.analysis.BaseLattice;
import it.unive.lisa.analysis.Lattice;
import it.unive.lisa.util.representation.StringRepresentation;
import it.unive.lisa.util.representation.StructuredRepresentation;

/**
 * The reduced sign lattice {@code {⊤, 0+, -, ⊥}}, where {@code 0+} abstracts
 * the non-negative numbers and {@code -} the negative ones.
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
public final class ReducedSignLattice implements BaseLattice<ReducedSignLattice> {

	/**
	 * The top element, abstracting any number.
	 */
	public static final ReducedSignLattice TOP = new ReducedSignLattice((byte) 0);

	/**
	 * The bottom element, abstracting no number.
	 */
	public static final ReducedSignLattice BOTTOM = new ReducedSignLattice((byte) 1);

	/**
	 * The element abstracting the non-negative numbers ({@code 0+}).
	 */
	public static final ReducedSignLattice NON_NEG = new ReducedSignLattice((byte) 2);

	/**
	 * The element abstracting the negative numbers ({@code -}).
	 */
	public static final ReducedSignLattice NEG = new ReducedSignLattice((byte) 3);

	private final byte sign;

	private ReducedSignLattice(
			byte sign) {
		this.sign = sign;
	}

	/**
	 * Yields the abstraction of the number {@code v}.
	 *
	 * @param v the number
	 *
	 * @return {@link #NON_NEG} if {@code v >= 0}, {@link #NEG} otherwise
	 */
	public static ReducedSignLattice of(
			double v) {
		return v >= 0 ? NON_NEG : NEG;
	}

	/**
	 * Yields {@code true} if this is {@code 0+}.
	 *
	 * @return whether this is {@code 0+}
	 */
	public boolean isNonNegative() {
		return this == NON_NEG;
	}

	/**
	 * Yields {@code true} if this is {@code -}.
	 *
	 * @return whether this is {@code -}
	 */
	public boolean isNegative() {
		return this == NEG;
	}

	@Override
	public ReducedSignLattice top() {
		return TOP;
	}

	@Override
	public ReducedSignLattice bottom() {
		return BOTTOM;
	}

	@Override
	public ReducedSignLattice lubAux(
			ReducedSignLattice other) {
		// 0+ and - are the only elements that are neither top nor bottom
		return TOP;
	}

	@Override
	public boolean lessOrEqualAux(
			ReducedSignLattice other) {
		return false;
	}

	@Override
	public StructuredRepresentation representation() {
		if (isBottom())
			return Lattice.bottomRepresentation();
		if (isTop())
			return Lattice.topRepresentation();
		return new StringRepresentation(isNonNegative() ? "0+" : "-");
	}

	@Override
	public String toString() {
		return representation().toString();
	}

	@Override
	public int hashCode() {
		return sign;
	}

	@Override
	public boolean equals(
			Object obj) {
		return obj instanceof ReducedSignLattice && ((ReducedSignLattice) obj).sign == sign;
	}
}
