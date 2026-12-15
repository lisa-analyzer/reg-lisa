package it.unipr.analysis;

import it.unive.lisa.analysis.SemanticException;
import it.unive.lisa.analysis.SemanticOracle;
import it.unive.lisa.analysis.nonrelational.value.BaseNonRelationalValueDomain;
import it.unive.lisa.analysis.nonrelational.value.ValueEnvironment;
import it.unive.lisa.lattices.Satisfiability;
import it.unive.lisa.lattices.numeric.SignLattice;
import it.unive.lisa.program.cfg.ProgramPoint;
import it.unive.lisa.symbolic.SymbolicExpression;
import it.unive.lisa.symbolic.value.BinaryExpression;
import it.unive.lisa.symbolic.value.Constant;
import it.unive.lisa.symbolic.value.Identifier;
import it.unive.lisa.symbolic.value.UnaryExpression;
import it.unive.lisa.symbolic.value.ValueExpression;
import it.unive.lisa.symbolic.value.operator.AdditionOperator;
import it.unive.lisa.symbolic.value.operator.DivisionOperator;
import it.unive.lisa.symbolic.value.operator.MultiplicationOperator;
import it.unive.lisa.symbolic.value.operator.SubtractionOperator;
import it.unive.lisa.symbolic.value.operator.binary.BinaryOperator;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonEq;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonGe;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonGt;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonLe;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonLt;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonNe;
import it.unive.lisa.symbolic.value.operator.binary.NumericMax;
import it.unive.lisa.symbolic.value.operator.unary.NumericNegation;

/**
 * The reduced sign domain {@code {⊤, 0+, -, ⊥}} (see
 * {@link ReducedSignLattice}), used in the sign analysis example of the paper.
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
public class ReducedSignDomain implements BaseNonRelationalValueDomain<ReducedSignLattice> {

	private static final ReducedSignLattice[] ATOMS = { ReducedSignLattice.NEG, ReducedSignLattice.NON_NEG };

	@Override
	public ReducedSignLattice top() {
		return ReducedSignLattice.TOP;
	}

	@Override
	public ReducedSignLattice bottom() {
		return ReducedSignLattice.BOTTOM;
	}

	@Override
	public ReducedSignLattice evalConstant(
			Constant constant,
			ProgramPoint pp,
			SemanticOracle oracle) {
		if (constant.getValue() instanceof Number)
			return ReducedSignLattice.of(((Number) constant.getValue()).doubleValue());
		return ReducedSignLattice.TOP;
	}

	@Override
	public ReducedSignLattice evalUnaryExpression(
			UnaryExpression expression,
			ReducedSignLattice arg,
			ProgramPoint pp,
			SemanticOracle oracle) {
		if (arg.isBottom())
			return ReducedSignLattice.BOTTOM;
		if (expression.getOperator() == NumericNegation.INSTANCE)
			// -(-) is positive, -(0+) is non-positive
			return arg.isNegative() ? ReducedSignLattice.NON_NEG : ReducedSignLattice.TOP;
		return ReducedSignLattice.TOP;
	}

	@Override
	public ReducedSignLattice evalBinaryExpression(
			BinaryExpression expression,
			ReducedSignLattice left,
			ReducedSignLattice right,
			ProgramPoint pp,
			SemanticOracle oracle) {
		if (left.isBottom() || right.isBottom())
			return ReducedSignLattice.BOTTOM;
		BinaryOperator op = expression.getOperator();
		if (op instanceof NumericMax) {
			if (left.isNonNegative() || right.isNonNegative())
				return ReducedSignLattice.NON_NEG;
			if (left.isNegative() && right.isNegative())
				return ReducedSignLattice.NEG;
			return ReducedSignLattice.TOP;
		}
		if (left.isTop() || right.isTop())
			return ReducedSignLattice.TOP;
		boolean same = left.equals(right);
		if (op instanceof AdditionOperator)
			return same ? left : ReducedSignLattice.TOP;
		if (op instanceof SubtractionOperator)
			// 0+ - (-) is positive, (-) - 0+ is negative
			return same ? ReducedSignLattice.TOP : left;
		if (op instanceof MultiplicationOperator)
			// 0+ * 0+ and (-) * (-) are non-negative, 0+ * (-) is non-positive
			return same ? ReducedSignLattice.NON_NEG : ReducedSignLattice.TOP;
		if (op instanceof DivisionOperator)
			// a division by zero has no result
			return same ? ReducedSignLattice.NON_NEG
					: left.isNegative() ? ReducedSignLattice.NEG : ReducedSignLattice.TOP;
		return ReducedSignLattice.TOP;
	}

	@Override
	public Satisfiability satisfiesBinaryExpression(
			BinaryExpression expression,
			ReducedSignLattice left,
			ReducedSignLattice right,
			ProgramPoint pp,
			SemanticOracle oracle) {
		if (left.isBottom() || right.isBottom())
			return Satisfiability.BOTTOM;
		BinaryOperator op = expression.getOperator();
		if (!isComparison(op) || left.isTop() || right.isTop() || left.equals(right))
			return Satisfiability.UNKNOWN;
		// one side is negative and the other one is non-negative
		boolean lessThan = left.isNegative();
		if (op instanceof ComparisonNe)
			return Satisfiability.SATISFIED;
		if (op instanceof ComparisonEq)
			return Satisfiability.NOT_SATISFIED;
		boolean holds = (op instanceof ComparisonLt || op instanceof ComparisonLe) == lessThan;
		return holds ? Satisfiability.SATISFIED : Satisfiability.NOT_SATISFIED;
	}

	/**
	 * Assumes a comparison {@code x op e} (or {@code e op x}): the value of
	 * {@code x} becomes the join of its meets with {@code -} and {@code 0+}
	 * that contain a value {@code v} such that {@code v op e} might hold. When
	 * {@code e} is a numeric constant, its exact value is used (e.g.,
	 * {@code x < 0} refines {@code x} to {@code -}, and {@code x >= 0} to
	 * {@code 0+}).
	 */
	@Override
	public ValueEnvironment<ReducedSignLattice> assumeBinaryExpression(
			ValueEnvironment<ReducedSignLattice> environment,
			BinaryExpression expression,
			ProgramPoint src,
			ProgramPoint dest,
			SemanticOracle oracle)
			throws SemanticException {
		BinaryOperator op = expression.getOperator();
		if (!isComparison(op))
			return environment;
		ValueExpression left = (ValueExpression) expression.getLeft();
		ValueExpression right = (ValueExpression) expression.getRight();
		Identifier id;
		ValueExpression other;
		if (left instanceof Identifier) {
			id = (Identifier) left;
			other = right;
		} else if (right instanceof Identifier) {
			id = (Identifier) right;
			other = left;
			op = swap(op);
		} else
			return environment;

		ReducedSignLattice starting = environment.getState(id);
		if (starting.isBottom())
			return environment.bottom();
		ReducedSignLattice otherValue = eval(environment, other, src, oracle);
		if (otherValue.isBottom())
			return environment.bottom();

		ReducedSignLattice update = ReducedSignLattice.BOTTOM;
		for (ReducedSignLattice atom : ATOMS)
			if (mightHold(atom, op, other, otherValue))
				update = update.lub(starting.glb(atom));
		if (update.isBottom())
			return environment.bottom();
		return environment.putState(id, update);
	}

	/**
	 * Yields {@code true} if {@code v op e} might hold for some value {@code v}
	 * abstracted by {@code atom} ({@code -} or {@code 0+}) and some value of
	 * {@code e}, abstracted by {@code value}.
	 */
	private static boolean mightHold(
			ReducedSignLattice atom,
			BinaryOperator op,
			ValueExpression e,
			ReducedSignLattice value) {
		if (op instanceof ComparisonNe)
			return true;
		if (e instanceof Constant && ((Constant) e).getValue() instanceof Number) {
			double k = ((Number) ((Constant) e).getValue()).doubleValue();
			if (atom.isNegative())
				// v ranges over (-inf, 0)
				return op instanceof ComparisonLt || op instanceof ComparisonLe || k < 0;
			// v ranges over [0, +inf)
			if (op instanceof ComparisonGt || op instanceof ComparisonGe)
				return true;
			return op instanceof ComparisonLt ? k > 0 : k >= 0;
		}
		if (value.isTop() || value.equals(atom))
			return true;
		// v < w for each v and w abstracted by - and 0+, respectively
		boolean lessThan = atom.isNegative();
		if (op instanceof ComparisonEq)
			return false;
		return (op instanceof ComparisonLt || op instanceof ComparisonLe) == lessThan;
	}

	private static boolean isComparison(
			BinaryOperator op) {
		return op instanceof ComparisonEq || op instanceof ComparisonNe || op instanceof ComparisonLt
				|| op instanceof ComparisonLe || op instanceof ComparisonGt || op instanceof ComparisonGe;
	}

	private static BinaryOperator swap(
			BinaryOperator op) {
		if (op instanceof ComparisonLt)
			return ComparisonGt.INSTANCE;
		if (op instanceof ComparisonGt)
			return ComparisonLt.INSTANCE;
		if (op instanceof ComparisonLe)
			return ComparisonGe.INSTANCE;
		if (op instanceof ComparisonGe)
			return ComparisonLe.INSTANCE;
		return op;
	}

	/**
	 * Returns the {@link CombinationDomainLattice.ExpressionEvaluator} deriving
	 * reduced signs from symbolic expressions: constants and operators are
	 * evaluated by this domain, identifiers are looked up in the value
	 * environment, {@code inputIntv()} is {@code 0+}, and the other inputs get
	 * the sign constrained by the path condition.
	 *
	 * @return the reduced sign evaluator
	 */
	public static CombinationDomainLattice.ExpressionEvaluator<ReducedSignLattice> evaluator() {
		return ReducedSignDomain::derive;
	}

	private static ReducedSignLattice derive(
			SymbolicExpression expr,
			ValueEnvironment<ReducedSignLattice> env,
			SymbolicDomainLattice sym) {
		ReducedSignDomain domain = new ReducedSignDomain();
		if (expr instanceof Constant)
			return domain.evalConstant((Constant) expr, null, null);

		// inputs bounded by the path condition (see
		// CombinationDomain#abstraction)
		if (expr instanceof SymbolicVariable && env != null && env.knowsIdentifier((Identifier) expr))
			return env.getState((Identifier) expr);

		if (expr instanceof SymbolicVariable && ((SymbolicVariable) expr).getKind() == InputKind.INTV)
			return ReducedSignLattice.NON_NEG;

		if (expr instanceof SymbolicVariable)
			return sym == null ? ReducedSignLattice.TOP : fromSign(sym.getSignOf((SymbolicVariable) expr));

		if (expr instanceof Identifier)
			return env == null ? ReducedSignLattice.TOP : env.getState((Identifier) expr);

		if (expr instanceof UnaryExpression) {
			UnaryExpression un = (UnaryExpression) expr;
			return domain.evalUnaryExpression(un, derive(un.getExpression(), env, sym), null, null);
		}

		if (expr instanceof BinaryExpression) {
			BinaryExpression bin = (BinaryExpression) expr;
			return domain.evalBinaryExpression(bin, derive(bin.getLeft(), env, sym),
					derive(bin.getRight(), env, sym), null, null);
		}

		return ReducedSignLattice.TOP;
	}

	private static ReducedSignLattice fromSign(
			SignLattice sign) {
		if (sign.isBottom())
			return ReducedSignLattice.BOTTOM;
		if (sign.isPositive() || sign.isZero())
			return ReducedSignLattice.NON_NEG;
		if (sign.isNegative())
			return ReducedSignLattice.NEG;
		return ReducedSignLattice.TOP;
	}
}
