package it.unipr.analysis;

import it.unive.lisa.analysis.Lattice;
import it.unive.lisa.analysis.SemanticException;
import it.unive.lisa.analysis.SemanticOracle;
import it.unive.lisa.analysis.nonrelational.value.BaseNonRelationalValueDomain;
import it.unive.lisa.analysis.nonrelational.value.ValueEnvironment;
import it.unive.lisa.analysis.numeric.Sign;
import it.unive.lisa.analysis.value.ValueDomain;
import it.unive.lisa.lattices.Satisfiability;
import it.unive.lisa.lattices.numeric.SignLattice;
import it.unive.lisa.program.cfg.ProgramPoint;
import it.unive.lisa.program.cfg.statement.Ret;
import it.unive.lisa.program.cfg.statement.Statement;
import it.unive.lisa.symbolic.SymbolicExpression;
import it.unive.lisa.symbolic.value.BinaryExpression;
import it.unive.lisa.symbolic.value.Constant;
import it.unive.lisa.symbolic.value.Identifier;
import it.unive.lisa.symbolic.value.ValueExpression;
import it.unive.lisa.symbolic.value.Variable;
import it.unive.lisa.symbolic.value.operator.ComparisonOperator;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonLe;
import it.unive.lisa.symbolic.value.operator.binary.NumericMax;
import it.unive.lisa.type.Untyped;

/**
 * A combination domain that pairs a {@link SymbolicAbstractDomain} with any
 * non-relational value analysis ({@link ValueEnvironment}{@code <V>}), using
 * the symbolic component to <em>refine</em> the value environment rather than
 * running the two analyses fully independently in parallel.
 * <p>
 * Use {@link #forSign()} to obtain a sign-analysis instance and
 * {@link #forInterval()} for an interval-analysis instance.
 *
 * @param <V> the abstract value type stored in the value environment
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
public class CombinationDomain<V extends Lattice<V>> implements ValueDomain<CombinationDomainLattice<V>> {

	private final BaseNonRelationalValueDomain<V> domain;
	private final CombinationDomainLattice.ExpressionEvaluator<V> evaluator;

	/**
	 * Builds a combination domain with the given value-analysis domain and
	 * expression evaluator.
	 *
	 * @param domain    the non-relational value domain used for
	 *                      {@code satisfies} and {@code assume}
	 * @param evaluator the strategy for deriving abstract values from symbolic
	 *                      expressions (used for environment refinement)
	 */
	public CombinationDomain(
			BaseNonRelationalValueDomain<V> domain,
			CombinationDomainLattice.ExpressionEvaluator<V> evaluator) {
		this.domain = domain;
		this.evaluator = evaluator;
	}

	// -----------------------------------------------------------------------
	// Static factories
	// -----------------------------------------------------------------------

	/**
	 * Returns a {@link CombinationDomain} backed by sign analysis.
	 *
	 * @return the sign-based combination domain
	 */
	public static CombinationDomain<SignLattice> forSign() {
		return new CombinationDomain<>(new Sign(), CombinationDomainLattice.signEvaluator());
	}

	/**
	 * Returns a {@link CombinationDomain} backed by decimal interval analysis.
	 * Unlike LiSA's built-in integer interval domain, this variant supports
	 * non-integer constants (e.g., {@code Double}, {@code Float}).
	 *
	 * @return the decimal-interval-based combination domain
	 */
	public static CombinationDomain<DecimalInterval> forInterval() {
		return new CombinationDomain<>(new DecimalDomain(), CombinationDomainLattice.intervalEvaluator());
	}

	// -----------------------------------------------------------------------
	// Helpers
	// -----------------------------------------------------------------------

	private CombinationDomainLattice<V> newLattice(
			SymbolicDomainLattice symbolic, ValueEnvironment<V> env, ValueEnvironment<V> entry) {
		return new CombinationDomainLattice<>(symbolic, env, entry, evaluator);
	}

	/**
	 * Abstracts the symbolic state of the current large-statement: for each
	 * variable, its symbolic expression (over the values at block entry) is
	 * abstracted on {@code entry}, the value environment at the entry of the
	 * large-statement, and the result overrides the binding in {@code base}.
	 * This is where the bca of the large-statement is computed: before the
	 * evaluation, see {@link #prepareForAbstraction}.
	 */
	private ValueEnvironment<V> refine(
			SymbolicDomainLattice symbolic, ValueEnvironment<V> entry, ValueEnvironment<V> base,
			ProgramPoint pp, SemanticOracle oracle)
			throws SemanticException {
		if (symbolic.isTop() || symbolic.isBottom())
			return base;
		SymbolicAbstractDomain simplifier = new SymbolicAbstractDomain();
		ValueEnvironment<V> result = base;
		for (Identifier id : symbolic.getKeys()) {
			SymbolicExpression expr = symbolic.getSymbolicExpression(id);
			if (expr == null)
				continue;
			SymbolicExpression prepared = prepareForAbstraction(expr, entry, symbolic, simplifier, pp, oracle);
			result = result.putState(id, evaluator.evaluate(prepared, entry, symbolic));
		}
		return result;
	}

	/**
	 * Rewrites a symbolic expression into an equivalent one <em>on the states
	 * described by {@code entry}</em>, so that its abstraction on {@code entry}
	 * is more precise. Bottom-up, each {@code max(0, e)} becomes {@code e} when
	 * {@code e >= 0} holds on all those states, and {@code 0} when
	 * {@code e <= 0} does (otherwise it is kept); the result is then
	 * re-simplified, so that the linear parts can be merged into a single
	 * linear combination. The symbolic state itself is never changed: this is
	 * only used to compute the abstraction of the large-statement.
	 */
	private SymbolicExpression prepareForAbstraction(SymbolicExpression expr, ValueEnvironment<V> entry,
			SymbolicDomainLattice symbolic, SymbolicAbstractDomain simplifier, ProgramPoint pp,
			SemanticOracle oracle) throws SemanticException {
		if (!(expr instanceof BinaryExpression))
			return expr;
		BinaryExpression bin = (BinaryExpression) expr;
		SymbolicExpression left = prepareForAbstraction(bin.getLeft(), entry, symbolic, simplifier, pp, oracle);
		SymbolicExpression right = prepareForAbstraction(bin.getRight(), entry, symbolic, simplifier, pp, oracle);

		if (bin.getOperator() instanceof NumericMax && (isZero(left) || isZero(right))) {
			SymbolicExpression zero = isZero(left) ? left : right;
			SymbolicExpression arg = isZero(left) ? right : left;
			Satisfiability nonNeg = signOf(arg, zero, entry, symbolic, pp, oracle);
			if (nonNeg == Satisfiability.SATISFIED)
				return arg;
			if (nonNeg == Satisfiability.NOT_SATISFIED)
				return zero;
		}

		BinaryExpression rebuilt = new BinaryExpression(bin.getStaticType(), left, right, bin.getOperator(),
				bin.getCodeLocation());
		return simplifier.normalize(rebuilt, symbolic);
	}

	/**
	 * Decides the sign of {@code arg} on the states described by {@code entry}:
	 * {@code SATISFIED} if {@code arg >= 0} always holds, {@code NOT_SATISFIED}
	 * if {@code arg <= 0} always holds, {@code UNKNOWN} otherwise. The abstract
	 * value of {@code arg} is bound to a fresh variable, which is then compared
	 * with {@code 0} by the value domain.
	 */
	private Satisfiability signOf(SymbolicExpression arg, SymbolicExpression zero, ValueEnvironment<V> entry,
			SymbolicDomainLattice symbolic, ProgramPoint pp, SemanticOracle oracle) throws SemanticException {
		Variable tmp = new Variable(Untyped.INSTANCE, "__max_arg", arg.getCodeLocation());
		ValueEnvironment<V> env = entry.putState(tmp, evaluator.evaluate(arg, entry, symbolic));
		BinaryExpression nonNeg = new BinaryExpression(Untyped.INSTANCE, zero, tmp, ComparisonLe.INSTANCE,
				arg.getCodeLocation());
		if (domain.satisfies(env, nonNeg, pp, oracle) == Satisfiability.SATISFIED)
			return Satisfiability.SATISFIED;
		BinaryExpression nonPos = new BinaryExpression(Untyped.INSTANCE, tmp, zero, ComparisonLe.INSTANCE,
				arg.getCodeLocation());
		if (domain.satisfies(env, nonPos, pp, oracle) == Satisfiability.SATISFIED)
			return Satisfiability.NOT_SATISFIED;
		return Satisfiability.UNKNOWN;
	}

	// -----------------------------------------------------------------------
	// ValueDomain operations
	// -----------------------------------------------------------------------

	/**
	 * Checks whether {@code expression} is satisfied in {@code state} by
	 * combining the satisfiability results from both the symbolic component
	 * (via {@link SymbolicAbstractDomain}) and the value environment (via the
	 * underlying {@link BaseNonRelationalValueDomain}).
	 */
	@Override
	public Satisfiability satisfies(CombinationDomainLattice<V> state, ValueExpression expression,
			ProgramPoint pp, SemanticOracle oracle) throws SemanticException {
		return new SymbolicAbstractDomain().satisfies(state.getSymbolic(), expression, pp, oracle)
				.and(domain.satisfies(state.getEnv(), expression, pp, oracle));
	}

	/**
	 * Handles an assignment {@code id := expression}. The symbolic component is
	 * updated with the evaluated symbolic expression; at a loop join point the
	 * pre-loop symbolic state is discarded (reset to top) so that loop-carried
	 * symbolic expressions do not accumulate. The value environment is then
	 * refined using the new symbolic state.
	 */
	@Override
	public CombinationDomainLattice<V> assign(CombinationDomainLattice<V> state, Identifier id,
			ValueExpression expression, ProgramPoint pp, SemanticOracle oracle) throws SemanticException {
		boolean isJoinPoint = pp.getCFG().getIngoingEdges((Statement) pp).size() > 1;

		SymbolicDomainLattice in = isJoinPoint ? state.getSymbolic().top() : state.getSymbolic();
		// a top symbolic state means that a new large-statement starts here:
		// the current environment becomes the block-entry environment
		ValueEnvironment<V> entry = in.isTop() ? state.getEnv() : state.getEntryEnv();

		SymbolicDomainLattice rst = new SymbolicAbstractDomain().assign(in, id, expression, pp, oracle);
		ValueEnvironment<V> sign = refine(rst, entry, state.getEnv(), pp, oracle);
		return newLattice(rst, sign, entry);
	}

	private static boolean isZero(SymbolicExpression e) {
		return e instanceof Constant && ((Constant) e).getValue() instanceof Number
				&& ((Number) ((Constant) e).getValue()).doubleValue() == 0.0;
	}

	/**
	 * Advances the abstract state past {@code expression} without an
	 * assignment.
	 * <ul>
	 * <li>At a {@link Ret} statement: refines the value environment from the
	 * current symbolic state (unless the program point is a join point, in
	 * which case refinement is skipped), then resets the symbolic component to
	 * top.</li>
	 * <li>At a join point with a non-guard expression: resets the symbolic
	 * component to top, preserving the value environment.</li>
	 * <li>At a guard expression (comparison): refines the value environment
	 * from the symbolic state and resets the symbolic component to top.</li>
	 * <li>Otherwise: the state is returned unchanged.</li>
	 * </ul>
	 */
	@Override
	public CombinationDomainLattice<V> smallStepSemantics(CombinationDomainLattice<V> state,
			ValueExpression expression, ProgramPoint pp, SemanticOracle oracle) throws SemanticException {

		boolean isGuard = expression instanceof BinaryExpression
				&& ((BinaryExpression) expression).getOperator() instanceof ComparisonOperator;

		boolean isJoinPoint = pp.getCFG().getIngoingEdges((Statement) pp).size() > 1;

		if (pp instanceof Ret) {
			if (isJoinPoint) {
				return newLattice(state.getSymbolic().top(), state.getEnv(), state.getEnv());
			} else {
				// the value environment is already refined after each
				// assignment
				return newLattice(state.getSymbolic().top(), state.getEnv(), state.getEnv());
			}
		}

		if (isJoinPoint && !isGuard) {
			return newLattice(state.getSymbolic().top(), state.getEnv(), state.getEnv());
		} else if (!isGuard) {
			return state;
		} else {
			// the value environment is already refined after each assignment
			return newLattice(state.getSymbolic().top(), state.getEnv(), state.getEnv());
		}
	}

	/**
	 * Assumes that {@code expression} holds, refining the value environment by
	 * first applying symbolic refinement and then delegating to the underlying
	 * value domain's {@code assume}. The symbolic component is reset to top
	 * afterward.
	 */
	@Override
	public CombinationDomainLattice<V> assume(CombinationDomainLattice<V> state,
			ValueExpression expression, ProgramPoint src, ProgramPoint dest, SemanticOracle oracle)
			throws SemanticException {
		// the value environment is already refined after each assignment
		ValueEnvironment<V> assumed = domain.assume(state.getEnv(), expression, src, dest, oracle);
		return newLattice(state.getSymbolic().top(), assumed, assumed);
	}

	/**
	 * Returns the initial (top) lattice element for this domain: a
	 * {@link CombinationDomainLattice} whose symbolic component is top and
	 * whose value environment is seeded from the top element of the underlying
	 * value domain.
	 */
	@Override
	public CombinationDomainLattice<V> makeLattice() {
		return new CombinationDomainLattice<>(evaluator, domain.top());
	}
}
