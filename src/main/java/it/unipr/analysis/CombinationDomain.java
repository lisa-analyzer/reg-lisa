package it.unipr.analysis;

import it.unive.lisa.analysis.Lattice;
import it.unive.lisa.analysis.SemanticException;
import it.unive.lisa.analysis.SemanticOracle;
import it.unive.lisa.analysis.nonrelational.value.BaseNonRelationalValueDomain;
import it.unive.lisa.analysis.nonrelational.value.ValueEnvironment;
import it.unive.lisa.analysis.value.ValueDomain;
import it.unive.lisa.lattices.Satisfiability;
import it.unive.lisa.lattices.numeric.SignLattice;
import it.unive.lisa.program.cfg.ProgramPoint;
import it.unive.lisa.program.cfg.edge.Edge;
import it.unive.lisa.program.cfg.edge.FalseEdge;
import it.unive.lisa.program.cfg.edge.TrueEdge;
import it.unive.lisa.program.cfg.statement.Ret;
import it.unive.lisa.program.cfg.statement.Statement;
import it.unive.lisa.symbolic.SymbolicExpression;
import it.unive.lisa.symbolic.value.BinaryExpression;
import it.unive.lisa.symbolic.value.Constant;
import it.unive.lisa.symbolic.value.Identifier;
import it.unive.lisa.symbolic.value.UnaryExpression;
import it.unive.lisa.symbolic.value.ValueExpression;
import it.unive.lisa.symbolic.value.Variable;
import it.unive.lisa.symbolic.value.operator.ComparisonOperator;
import it.unive.lisa.symbolic.value.operator.binary.BinaryOperator;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonLe;
import it.unive.lisa.symbolic.value.operator.binary.LogicalAnd;
import it.unive.lisa.symbolic.value.operator.binary.LogicalOr;
import it.unive.lisa.symbolic.value.operator.binary.NumericMax;
import it.unive.lisa.type.Untyped;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A combination domain that pairs a {@link SymbolicAbstractDomain} with any
 * non-relational value analysis ({@link ValueEnvironment}{@code <V>}),
 * implementing the abstract semantics of regular commands where
 * large-statements are executed symbolically. A large-statement is a maximal
 * sequence of {@code skip}, assignments and guards not containing {@code ⊕} or
 * {@code *}: it is executed symbolically from {@code s_ι = ⟨true, [x ↦ x]⟩},
 * and its abstract semantics on the abstract state {@code a} at its beginning
 * (the <em>entry environment</em>) is the abstraction of the resulting symbolic
 * state {@code ⟨s_b, s_e⟩}, i.e., {@code α{[x ↦ ⦇s_e(x)⦈σ] | σ ∈ γ(a), ⦇s_b⦈σ =
 * true}} (see {@link #abstraction}). The abstract semantics of {@code c1 ⊕ c2}
 * is the join of the ones of its branches, and the one of {@code (c)*} is the
 * join of its iterates (see {@link #assume}).
 * <p>
 * Use {@link #forSign()} to obtain a sign-analysis instance and
 * {@link #forInterval()} for an interval-analysis instance.
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 *
 * @param <V> the abstract value type stored in the value environment
 */
public class CombinationDomain<V extends Lattice<V>> implements ValueDomain<CombinationDomainLattice<V>> {

	private final BaseNonRelationalValueDomain<V> domain;
	private final CombinationDomainLattice.ExpressionEvaluator<V> evaluator;

	/**
	 * The default value of {@link #maxIterates}.
	 */
	public static final int DEFAULT_MAX_ITERATES = 10;

	/**
	 * The number of iterates of each loop that are kept apart (see
	 * {@link CombinationDomainLattice#shiftIterates}): the iterates after
	 * {@code maxIterates} iterations are joined, and the standard loop fixpoint
	 * is computed from them.
	 */
	private final int maxIterates;

	/**
	 * Whether large-statements are executed symbolically (the abstract
	 * semantics {@code ⦇·⦈♯} on large-statements). If {@code false}, each
	 * statement is a large-statement by itself, and the abstraction is computed
	 * after each statement: this is the standard abstract semantics of regular
	 * commands {@code ⦇·⦈♭}, where {@code ⦇e⦈♭a = α(⦇e⦈γ(a))} for each basic
	 * expression {@code e}, and {@code ⊕} and {@code *} are interpreted as in
	 * {@code ⦇·⦈♯} (see {@link #standard()}).
	 */
	private final boolean largeStatements;

	/**
	 * Builds a combination domain with the given value-analysis domain and
	 * expression evaluator.
	 *
	 * @param domain    the non-relational value domain used for
	 *                      {@code satisfies} and {@code assume}
	 * @param evaluator the strategy for deriving abstract values from symbolic
	 *                      expressions
	 */
	public CombinationDomain(
			BaseNonRelationalValueDomain<V> domain,
			CombinationDomainLattice.ExpressionEvaluator<V> evaluator) {
		this(domain, evaluator, DEFAULT_MAX_ITERATES);
	}

	/**
	 * Builds a combination domain with the given value-analysis domain,
	 * expression evaluator, and number of iterates of each loop kept apart.
	 *
	 * @param domain      the non-relational value domain used for
	 *                        {@code satisfies} and {@code assume}
	 * @param evaluator   the strategy for deriving abstract values from
	 *                        symbolic expressions
	 * @param maxIterates the number of iterates of each loop that are kept
	 *                        apart before computing the standard loop fixpoint
	 */
	public CombinationDomain(
			BaseNonRelationalValueDomain<V> domain,
			CombinationDomainLattice.ExpressionEvaluator<V> evaluator,
			int maxIterates) {
		this(domain, evaluator, maxIterates, true);
	}

	private CombinationDomain(
			BaseNonRelationalValueDomain<V> domain,
			CombinationDomainLattice.ExpressionEvaluator<V> evaluator,
			int maxIterates,
			boolean largeStatements) {
		this.domain = domain;
		this.evaluator = evaluator;
		this.maxIterates = Math.max(0, maxIterates);
		this.largeStatements = largeStatements;
	}

	/**
	 * Yields the standard abstract semantics of regular commands on the same
	 * value domain, i.e., {@code ⦇·⦈♭}, where each statement is abstracted on
	 * its own: {@code ⦇e⦈♭a = α(⦇e⦈γ(a))} for each basic expression {@code e},
	 * {@code ⦇c1 ⊕ c2⦈♭a = ⦇c1⦈♭a ⊔ ⦇c2⦈♭a}, and {@code ⦇(c)*⦈♭a = ⊔{(⦇c⦈♭)^n a
	 * | n ∈ ℕ}}. It is computed as this domain, where each statement is a
	 * large-statement by itself, and it is the baseline the abstract semantics
	 * on large-statements improves on.
	 *
	 * @return the domain computing the standard abstract semantics
	 */
	public CombinationDomain<V> standard() {
		return new CombinationDomain<>(domain, evaluator, maxIterates, false);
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
		return new CombinationDomain<>(new SignDomain(), CombinationDomainLattice.signEvaluator());
	}

	/**
	 * Returns a {@link CombinationDomain} backed by sign analysis, keeping
	 * apart the first {@code maxIterates} iterates of each loop.
	 *
	 * @param maxIterates the number of iterates of each loop kept apart
	 *
	 * @return the sign-based combination domain
	 */
	public static CombinationDomain<SignLattice> forSign(int maxIterates) {
		return new CombinationDomain<>(new SignDomain(), CombinationDomainLattice.signEvaluator(), maxIterates);
	}

	/**
	 * Returns a {@link CombinationDomain} backed by the reduced sign domain
	 * {@code {⊤, 0+, -, ⊥}} (see {@link ReducedSignDomain}).
	 *
	 * @return the reduced-sign-based combination domain
	 */
	public static CombinationDomain<ReducedSignLattice> forReducedSign() {
		return new CombinationDomain<>(new ReducedSignDomain(), ReducedSignDomain.evaluator());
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

	/**
	 * Returns a {@link CombinationDomain} backed by decimal interval analysis,
	 * keeping apart the first {@code maxIterates} iterates of each loop.
	 *
	 * @param maxIterates the number of iterates of each loop kept apart
	 *
	 * @return the decimal-interval-based combination domain
	 */
	public static CombinationDomain<DecimalInterval> forInterval(int maxIterates) {
		return new CombinationDomain<>(new DecimalDomain(), CombinationDomainLattice.intervalEvaluator(),
				maxIterates);
	}

	// -----------------------------------------------------------------------
	// Helpers
	// -----------------------------------------------------------------------

	private CombinationDomainLattice<V> newLattice(
			SymbolicDomainLattice symbolic, ValueEnvironment<V> env, ValueEnvironment<V> entry) {
		return new CombinationDomainLattice<>(symbolic, env, entry, evaluator);
	}

	/**
	 * Abstracts the symbolic state {@code ⟨s_b, s_e⟩} of the current
	 * large-statement, executed from the abstract state {@code entry} at its
	 * entry, i.e., computes (an over-approximation of) {@code bca(⦇⟨s_b, s_e⟩⦈)
	 * entry = α{[x ↦ ⦇s_e(x)⦈σ] | σ ∈ γ(entry), ⦇s_b⦈σ = true}}:
	 * <ol>
	 * <li>the path condition {@code s_b} is assumed on {@code entry} (see
	 * {@link #assumePathCondition}), approximating {@code α{σ ∈ γ(entry) |
	 * ⦇s_b⦈σ = true}};</li>
	 * <li>the symbolic expression {@code s_e(x)} of each variable assigned in
	 * the large-statement is evaluated on the result (see
	 * {@link #prepareForAbstraction}), while the other variables, mapped to
	 * themselves by {@code s_e}, keep their value.</li>
	 * </ol>
	 * The symbolic top element stands for the initial symbolic state
	 * {@code s_ι = ⟨true, [x ↦ x]⟩}, whose abstraction is {@code entry}.
	 */
	private ValueEnvironment<V> abstraction(SymbolicDomainLattice symbolic, ValueEnvironment<V> entry,
			ProgramPoint pp, SemanticOracle oracle) throws SemanticException {
		if (symbolic.isBottom())
			return entry.bottom();
		if (symbolic.isTop())
			return entry;
		ValueEnvironment<V> filtered = assumePathCondition(symbolic, entry, pp, oracle);
		if (filtered.isBottom())
			return filtered;
		SymbolicAbstractDomain simplifier = new SymbolicAbstractDomain();
		ValueEnvironment<V> result = filtered.forgetIdentifiersIf(id -> id instanceof SymbolicVariable, pp);
		for (Identifier id : symbolic.getKeys()) {
			SymbolicExpression expr = symbolic.getSymbolicExpression(id);
			if (expr == null)
				continue;
			SymbolicExpression prepared = prepareForAbstraction(expr, filtered, symbolic, simplifier, pp, oracle);
			result = result.putState(id, evaluator.evaluate(prepared, filtered, symbolic));
		}
		return result;
	}

	/**
	 * Assumes the path condition of {@code symbolic} on {@code entry}. The
	 * symbolic inputs occurring in the path condition are first added to the
	 * environment, with the value derived by the evaluator (e.g.,
	 * {@code [0, 1]} for {@code inputIntv()}), so that the path condition can
	 * refine them as well: the evaluators use these values in place of the
	 * default ones. Each conjunct is then assumed in turn (see
	 * {@link #assumeAtom}), repeating until the environment is stable (local
	 * iterations, bounded by {@link #PATH_CONDITION_ITERATIONS}).
	 */
	private ValueEnvironment<V> assumePathCondition(SymbolicDomainLattice symbolic, ValueEnvironment<V> entry,
			ProgramPoint pp, SemanticOracle oracle) throws SemanticException {
		if (entry.isBottom())
			return entry;
		List<SymbolicExpression> atoms = new ArrayList<>();
		conjuncts(symbolic.getPathCondition(), atoms);
		ValueEnvironment<V> result = entry;
		for (SymbolicVariable in : inputsOf(symbolic.getPathCondition()))
			if (!result.knowsIdentifier(in))
				result = result.putState(in, evaluator.evaluate(in, entry, symbolic));

		for (int i = 0; i < PATH_CONDITION_ITERATIONS; i++) {
			ValueEnvironment<V> previous = result;
			for (SymbolicExpression atom : atoms) {
				result = assumeAtom(result, atom, pp, oracle);
				if (result.isBottom())
					return result;
			}
			if (result.equals(previous))
				break;
		}
		return result;
	}

	/**
	 * Maximum number of passes over the path condition in
	 * {@link #assumePathCondition}.
	 */
	private static final int PATH_CONDITION_ITERATIONS = 3;

	private static void conjuncts(SymbolicExpression expr, List<SymbolicExpression> out) {
		if (expr instanceof BinaryExpression && ((BinaryExpression) expr).getOperator() == LogicalAnd.INSTANCE) {
			conjuncts(((BinaryExpression) expr).getLeft(), out);
			conjuncts(((BinaryExpression) expr).getRight(), out);
		} else if (!(expr instanceof Constant && Boolean.TRUE.equals(((Constant) expr).getValue())))
			out.add(expr);
	}

	private static Set<SymbolicVariable> inputsOf(SymbolicExpression expr) {
		Set<SymbolicVariable> result = new LinkedHashSet<>();
		collectInputs(expr, result);
		return result;
	}

	private static void collectInputs(SymbolicExpression expr, Set<SymbolicVariable> out) {
		if (expr instanceof SymbolicVariable)
			out.add((SymbolicVariable) expr);
		else if (expr instanceof BinaryExpression) {
			collectInputs(((BinaryExpression) expr).getLeft(), out);
			collectInputs(((BinaryExpression) expr).getRight(), out);
		} else if (expr instanceof UnaryExpression)
			collectInputs(((UnaryExpression) expr).getExpression(), out);
	}

	/**
	 * Assumes the guard {@code atom}, in negation normal form, on {@code env}.
	 * Conjunctions and disjunctions are handled compositionally. Each
	 * comparison is assumed as it is and, when both of its sides are linear,
	 * also after being solved for each of its variables:
	 * {@code c * v + rest op 0} is assumed as {@code v op -rest / c} (with
	 * {@code op} reversed when {@code c < 0}), since the value domain only
	 * refines a variable occurring alone on one side of a comparison.
	 */
	private ValueEnvironment<V> assumeAtom(ValueEnvironment<V> env, SymbolicExpression atom, ProgramPoint pp,
			SemanticOracle oracle) throws SemanticException {
		if (env.isBottom() || !(atom instanceof ValueExpression))
			return env;
		if (atom instanceof BinaryExpression) {
			BinaryExpression bin = (BinaryExpression) atom;
			BinaryOperator op = bin.getOperator();
			if (op == LogicalAnd.INSTANCE)
				return assumeAtom(assumeAtom(env, bin.getLeft(), pp, oracle), bin.getRight(), pp, oracle);
			if (op == LogicalOr.INSTANCE)
				return assumeAtom(env, bin.getLeft(), pp, oracle).lub(assumeAtom(env, bin.getRight(), pp, oracle));
			if (op instanceof ComparisonOperator) {
				ValueEnvironment<V> result = domain.assume(env, bin, pp, pp, oracle);
				SymbolicAbstractDomain linearizer = new SymbolicAbstractDomain();
				Optional<LinearCombination> left = linearizer.toLinearCombination(bin.getLeft());
				Optional<LinearCombination> right = linearizer.toLinearCombination(bin.getRight());
				if (left.isEmpty() || right.isEmpty())
					return result;
				LinearCombination lin = left.get().sub(right.get());
				if (lin.coefficients.size() < 2 && bin.getLeft() instanceof Variable)
					// already of the form v op k
					return result;
				for (Map.Entry<Variable, Float> term : lin.coefficients.entrySet()) {
					if (result.isBottom())
						return result;
					Variable v = term.getKey();
					float c = term.getValue();
					LinearCombination rest = lin.sub(LinearCombination.ofVariable(v).scale(c));
					SymbolicExpression bound = rest.scale(-1).divideBy(c).toExpression(Untyped.INSTANCE,
							atom.getCodeLocation());
					BinaryOperator solved = c > 0 ? op : GuardNormalizer.swapOperands(op);
					result = domain.assume(result,
							new BinaryExpression(Untyped.INSTANCE, v, bound, solved, atom.getCodeLocation()), pp, pp,
							oracle);
				}
				return result;
			}
		}
		return domain.assume(env, (ValueExpression) atom, pp, pp, oracle);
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
		Satisfiability result = null;
		for (CombinationDomainLattice<V> iterate : state.getIterates().values()) {
			Satisfiability sat = new SymbolicAbstractDomain().satisfies(iterate.getSymbolic(), expression, pp, oracle)
					.and(domain.satisfies(iterate.getEnv(), expression, pp, oracle));
			result = result == null ? sat : result.lub(sat);
		}
		return result;
	}

	/**
	 * Handles an assignment {@code id := expression}, following the symbolic
	 * semantics of large-statements:
	 * {@code ⦇x := a⦈⟨s_b, s_e⟩ = ⟨s_b, s_e[x ↦ ⦇a⦈⟨s_b, s_e⟩]⟩}. The value
	 * environment is the abstraction of the resulting symbolic state from the
	 * environment at the entry of the large-statement (see
	 * {@link #abstraction}). A symbolic top element means that a new
	 * large-statement starts here, and the current environment becomes its
	 * entry environment.
	 */
	@Override
	public CombinationDomainLattice<V> assign(CombinationDomainLattice<V> state, Identifier id,
			ValueExpression expression, ProgramPoint pp, SemanticOracle oracle) throws SemanticException {
		if (state.isPartitioned())
			return state.mapIterates(iterate -> assign(iterate, id, expression, pp, oracle));
		if (state.isBottom())
			return state;
		SymbolicDomainLattice in = !largeStatements || startsLargeStatement(pp) ? state.getSymbolic().top()
				: state.getSymbolic();
		ValueEnvironment<V> entry = in.isTop() ? state.getEnv() : state.getEntryEnv();
		SymbolicDomainLattice out = new SymbolicAbstractDomain().assign(in, id, expression, pp, oracle);
		ValueEnvironment<V> env = abstraction(out, entry, pp, oracle);
		if (env.isBottom())
			return state.bottom();
		return newLattice(out, env, entry);
	}

	private static boolean isZero(SymbolicExpression e) {
		return e instanceof Constant && ((Constant) e).getValue() instanceof Number
				&& ((Number) ((Constant) e).getValue()).doubleValue() == 0.0;
	}

	/**
	 * Advances the abstract state past {@code expression} without an
	 * assignment. Large-statements are the maximal sequences of {@code skip},
	 * assignments and guards not containing {@code ⊕} or {@code *}: the current
	 * large-statement ends, and its abstraction becomes the entry environment
	 * of a new one,
	 * <ul>
	 * <li>at the statements where a new large-statement starts (see
	 * {@link #startsLargeStatement});</li>
	 * <li>at the branching guards of the control flow graph (see
	 * {@link #isBranchingGuard}), i.e., the guards of the Kleene stars and of
	 * the conditionals: their outgoing edges start new large-statements with
	 * the guard or its negation (see {@link #assume});</li>
	 * <li>at {@link Ret} statements.</li>
	 * </ul>
	 * A guard {@code (b ?)} is not a branching guard, since its false branch
	 * reaches a {@link Ret}: it belongs to the current large-statement (see
	 * {@link #assume}), also when it is followed by a {@code ⊕}. Otherwise, the
	 * state is returned unchanged.
	 */
	@Override
	public CombinationDomainLattice<V> smallStepSemantics(CombinationDomainLattice<V> state,
			ValueExpression expression, ProgramPoint pp, SemanticOracle oracle) throws SemanticException {
		if (state.isPartitioned())
			return state.mapIterates(iterate -> smallStepSemantics(iterate, expression, pp, oracle));
		if (pp instanceof Ret || startsLargeStatement(pp) || isBranchingGuard(pp))
			return newLattice(state.getSymbolic().top(), state.getEnv(), state.getEnv());
		return state;
	}

	/**
	 * Yields {@code true} if a new large-statement starts at {@code pp}, i.e.,
	 * if {@code pp} is a join point (it has more than one predecessor: the end
	 * of a {@code ⊕} or the head of a {@code *}), or the first statement of a
	 * branch of a {@code ⊕}. Since LiSA removes the no-op statements of the
	 * control flow graph, the edges entering the branches of a {@code ⊕} leave
	 * the statement preceding it, which can be an assignment, a guard
	 * {@code (b ?)} (whose true edge then reaches each branch), or the guard of
	 * a Kleene star (whose false edge then reaches each branch): the first
	 * statement of a branch is then recognized as the only successor, along an
	 * edge of a given kind, of a statement with more than one outgoing edge of
	 * that kind towards statements that are not {@link Ret}.
	 */
	private static boolean startsLargeStatement(ProgramPoint pp) {
		if (!(pp instanceof Statement))
			return false;
		Collection<Edge> ingoing = pp.getCFG().getIngoingEdges((Statement) pp);
		if (ingoing.size() > 1)
			return true;
		if (ingoing.size() == 1) {
			Edge in = ingoing.iterator().next();
			return pp.getCFG().getOutgoingEdges(in.getSource()).stream()
					.filter(e -> e.getClass() == in.getClass() && isLive(e)).count() > 1;
		}
		return false;
	}

	/**
	 * Yields {@code true} if {@code pp} is a branching guard, i.e., a guard of
	 * the control flow graph whose true and false edges both reach statements
	 * that are not {@link Ret}: the guard of a Kleene star, or of a conditional
	 * {@code (b ? c)}, i.e., {@code (b?; c) ⊕ (¬b?)}. Since the {@code *} or
	 * {@code ⊕} starts before the guard, the current large-statement ends
	 * before it.
	 */
	private static boolean isBranchingGuard(ProgramPoint pp) {
		if (!(pp instanceof Statement))
			return false;
		Collection<Edge> outgoing = pp.getCFG().getOutgoingEdges((Statement) pp);
		return outgoing.stream().anyMatch(e -> e instanceof TrueEdge && isLive(e))
				&& outgoing.stream().anyMatch(e -> e instanceof FalseEdge && isLive(e));
	}

	private static boolean isLive(Edge edge) {
		return !(edge.getDestination() instanceof Ret);
	}

	/**
	 * Yields {@code true} if {@code pp} is the head of a loop, i.e., the guard
	 * of a Kleene star (see {@link LoopHeads}).
	 */
	private static boolean isLoopHead(ProgramPoint pp) {
		return pp instanceof Statement && LoopHeads.isLoopHead((Statement) pp);
	}

	/**
	 * Assumes that the guard {@code expression} holds, following the symbolic
	 * semantics of large-statements:
	 * {@code ⦇b?⦈⟨s_b, s_e⟩ = ⟨s_b ∧ ⦇b⦈⟨s_b, s_e⟩, s_e⟩} (see
	 * {@link SymbolicAbstractDomain#assume}). The guard, put in negation normal
	 * form (see {@link GuardNormalizer}), is evaluated in the current symbolic
	 * state and conjoined to the path condition; the value environment is the
	 * abstraction of the resulting symbolic state from the environment at the
	 * entry of the large-statement (see {@link #abstraction}). If the path
	 * condition is contradictory, or its abstraction is bottom, the result is
	 * bottom.
	 * <p>
	 * The guard of a Kleene star {@code (b ?; c)*} is the head of a loop of the
	 * control flow graph, whose outgoing edges are a true edge (towards the
	 * loop body) and a false edge (towards the loop exit). The abstract
	 * semantics of the Kleene star is the join of its iterates, {@code ⊔{(⦇b?;
	 * c⦈)^n a | n ∈ ℕ}}: hence, the iterates are not joined at the loop head
	 * (see {@link CombinationDomainLattice#getIterates}), and
	 * <ul>
	 * <li>the true edge starts a new iteration of each iterate (see
	 * {@link CombinationDomainLattice#shiftIterates}), whose large-statement
	 * begins with the guard {@code b?};</li>
	 * <li>the false edge joins the iterates (see
	 * {@link CombinationDomainLattice#joinIterates}), without assuming
	 * {@code !b}: as in regular commands, {@code (b?; c)*} does not constrain
	 * the states exiting the loop, and a loop exiting when {@code b} does not
	 * hold is written {@code (b?; c)*; (!b ?)}.</li>
	 * </ul>
	 */
	@Override
	public CombinationDomainLattice<V> assume(CombinationDomainLattice<V> state,
			ValueExpression expression, ProgramPoint src, ProgramPoint dest, SemanticOracle oracle)
			throws SemanticException {
		if (isLoopHead(src) && dest instanceof Statement) {
			Edge edge = src.getCFG().getEdgeConnecting((Statement) src, (Statement) dest);
			if (edge instanceof TrueEdge)
				state = state.shiftIterates(maxIterates);
			else if (edge instanceof FalseEdge)
				return state.joinIterates();
		}
		if (state.isPartitioned())
			return state.mapIterates(iterate -> assumeGuard(iterate, expression, src, dest, oracle));
		return assumeGuard(state, expression, src, dest, oracle);
	}

	private CombinationDomainLattice<V> assumeGuard(CombinationDomainLattice<V> state,
			ValueExpression expression, ProgramPoint src, ProgramPoint dest, SemanticOracle oracle)
			throws SemanticException {
		if (state.isBottom())
			return state;
		ValueExpression guard = GuardNormalizer.toNegationNormalForm(expression);
		SymbolicDomainLattice in = largeStatements ? state.getSymbolic() : state.getSymbolic().top();
		ValueEnvironment<V> entry = in.isTop() ? state.getEnv() : state.getEntryEnv();
		SymbolicDomainLattice out = new SymbolicAbstractDomain().assume(in, guard, src, dest, oracle);
		if (out.isBottom())
			return state.bottom();
		ValueEnvironment<V> env = abstraction(out, entry, src, oracle);
		if (env.isBottom())
			return state.bottom();
		return newLattice(out, env, entry);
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
