package it.unipr.analysis;

import it.unive.lisa.symbolic.SymbolicExpression;
import it.unive.lisa.symbolic.value.BinaryExpression;
import it.unive.lisa.symbolic.value.Constant;
import it.unive.lisa.symbolic.value.UnaryExpression;
import it.unive.lisa.symbolic.value.ValueExpression;
import it.unive.lisa.symbolic.value.operator.NegatableOperator;
import it.unive.lisa.symbolic.value.operator.binary.BinaryOperator;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonGe;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonGt;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonLe;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonLt;
import it.unive.lisa.symbolic.value.operator.binary.LogicalAnd;
import it.unive.lisa.symbolic.value.operator.binary.LogicalOr;
import it.unive.lisa.symbolic.value.operator.unary.LogicalNegation;

/**
 * Utilities on Boolean guards.
 * <p>
 * {@link #toNegationNormalForm(ValueExpression)} pushes logical negations down
 * to the comparisons, applying De Morgan's laws to conjunctions and
 * disjunctions. LiSA's {@link UnaryExpression#removeNegations()} is not used
 * for this purpose, since it maps {@code !(a && b)} to {@code a || b} without
 * negating the operands.
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
final class GuardNormalizer {

	private GuardNormalizer() {
	}

	/**
	 * Rewrites {@code guard} into an equivalent expression where logical
	 * negations only occur in front of expressions that cannot be negated
	 * syntactically (e.g., a variable).
	 *
	 * @param guard the guard to normalize
	 *
	 * @return the guard in negation normal form
	 */
	static ValueExpression toNegationNormalForm(ValueExpression guard) {
		return push(guard, false);
	}

	private static ValueExpression push(ValueExpression expr, boolean negate) {
		if (expr instanceof UnaryExpression) {
			UnaryExpression un = (UnaryExpression) expr;
			if (un.getOperator() == LogicalNegation.INSTANCE)
				return push((ValueExpression) un.getExpression(), !negate);
		}

		if (expr instanceof Constant && ((Constant) expr).getValue() instanceof Boolean) {
			if (!negate)
				return expr;
			boolean value = (Boolean) ((Constant) expr).getValue();
			return new Constant(expr.getStaticType(), !value, expr.getCodeLocation());
		}

		if (expr instanceof BinaryExpression) {
			BinaryExpression bin = (BinaryExpression) expr;
			BinaryOperator op = bin.getOperator();
			if (op == LogicalAnd.INSTANCE || op == LogicalOr.INSTANCE) {
				ValueExpression left = push((ValueExpression) bin.getLeft(), negate);
				ValueExpression right = push((ValueExpression) bin.getRight(), negate);
				BinaryOperator newOp = negate
						? (op == LogicalAnd.INSTANCE ? LogicalOr.INSTANCE : LogicalAnd.INSTANCE)
						: op;
				return new BinaryExpression(bin.getStaticType(), left, right, newOp, bin.getCodeLocation());
			}
			if (!negate)
				return expr;
			if (op instanceof NegatableOperator)
				return new BinaryExpression(bin.getStaticType(), bin.getLeft(), bin.getRight(),
						(BinaryOperator) ((NegatableOperator) op).opposite(), bin.getCodeLocation());
		}

		if (!negate)
			return expr;
		return new UnaryExpression(expr.getStaticType(), expr, LogicalNegation.INSTANCE, expr.getCodeLocation());
	}

	/**
	 * Yields the comparison operator {@code op'} such that {@code a op b} is
	 * equivalent to {@code b op' a} (e.g., {@code <} becomes {@code >}).
	 * Operators that are symmetric (equality, disequality) are returned
	 * unchanged.
	 *
	 * @param op the comparison operator
	 *
	 * @return the operator with swapped operands
	 */
	static BinaryOperator swapOperands(BinaryOperator op) {
		if (op == ComparisonLt.INSTANCE)
			return ComparisonGt.INSTANCE;
		if (op == ComparisonGt.INSTANCE)
			return ComparisonLt.INSTANCE;
		if (op == ComparisonLe.INSTANCE)
			return ComparisonGe.INSTANCE;
		if (op == ComparisonGe.INSTANCE)
			return ComparisonLe.INSTANCE;
		return op;
	}

	/**
	 * Yields {@code true} if {@code expr} is the Boolean constant
	 * {@code false}.
	 *
	 * @param expr the expression
	 *
	 * @return whether {@code expr} is {@code false}
	 */
	static boolean isFalse(SymbolicExpression expr) {
		return expr instanceof Constant && Boolean.FALSE.equals(((Constant) expr).getValue());
	}
}
