package it.unipr.analysis;

import it.unive.lisa.analysis.SemanticOracle;
import it.unive.lisa.analysis.numeric.Sign;
import it.unive.lisa.lattices.numeric.SignLattice;
import it.unive.lisa.program.cfg.ProgramPoint;
import it.unive.lisa.symbolic.value.BinaryExpression;
import it.unive.lisa.symbolic.value.Constant;
import it.unive.lisa.symbolic.value.operator.MultiplicationOperator;
import it.unive.lisa.symbolic.value.operator.SubtractionOperator;

/**
 * LiSA's {@link Sign} domain, with two changes:
 * <ul>
 * <li>constants of any numeric type are evaluated to their sign (LiSA's
 * {@link Sign} only handles {@link Integer} constants, and evaluates, e.g., the
 * {@link Float} constants produced by the symbolic simplifications to
 * top);</li>
 * <li>subtraction and multiplication yield top when one of the operands is top
 * and the other one is not zero (LiSA's {@link Sign} yields, e.g.,
 * {@code + - top = +} and {@code top * top = +}).</li>
 * </ul>
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
public class SignDomain extends Sign {

	@Override
	public SignLattice evalConstant(Constant constant, ProgramPoint pp, SemanticOracle oracle) {
		if (constant.getValue() instanceof Number) {
			double v = ((Number) constant.getValue()).doubleValue();
			return v == 0 ? SignLattice.ZERO : v > 0 ? SignLattice.POS : SignLattice.NEG;
		}
		return super.evalConstant(constant, pp, oracle);
	}

	@Override
	public SignLattice evalBinaryExpression(BinaryExpression expression, SignLattice left, SignLattice right,
			ProgramPoint pp, SemanticOracle oracle) {
		if (left.isBottom() || right.isBottom())
			return SignLattice.BOTTOM;
		if (expression.getOperator() instanceof SubtractionOperator && right.isTop())
			return SignLattice.TOP;
		if (expression.getOperator() instanceof MultiplicationOperator
				&& !left.isZero() && !right.isZero() && (left.isTop() || right.isTop()))
			return SignLattice.TOP;
		return super.evalBinaryExpression(expression, left, right, pp, oracle);
	}
}
