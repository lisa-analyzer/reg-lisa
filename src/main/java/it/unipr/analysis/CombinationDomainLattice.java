package it.unipr.analysis;

import it.unive.lisa.analysis.Lattice;
import it.unive.lisa.analysis.ScopeToken;
import it.unive.lisa.analysis.SemanticException;
import it.unive.lisa.analysis.nonrelational.value.ValueEnvironment;
import it.unive.lisa.analysis.value.ValueLattice;
import it.unive.lisa.lattices.numeric.SignLattice;
import it.unive.lisa.program.cfg.ProgramPoint;
import it.unive.lisa.symbolic.SymbolicExpression;
import it.unive.lisa.symbolic.value.BinaryExpression;
import it.unive.lisa.symbolic.value.Constant;
import it.unive.lisa.symbolic.value.Identifier;
import it.unive.lisa.symbolic.value.operator.binary.NumericMax;
import it.unive.lisa.util.numeric.MathNumber;
import it.unive.lisa.util.representation.StringRepresentation;
import it.unive.lisa.util.representation.StructuredRepresentation;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * The lattice element of {@link CombinationDomain}. Each element pairs a
 * {@link SymbolicDomainLattice} (tracking exact linear combinations of symbolic
 * input variables) with a {@link ValueEnvironment}{@code <V>} (recording the
 * abstract numeric value of each program variable). The two components are kept
 * consistent: whenever the symbolic component carries useful information,
 * {@link #refineEnvFromSymbolic} is used to narrow the value environment
 * accordingly.
 * <p>
 * Lattice operations follow a <em>keep-pre-loop-symbolic</em> policy: at a join
 * point (loop back-edge), {@link #lub} retains the pre-loop symbolic state
 * (from {@code this}) while using the back-edge symbolic state (from
 * {@code other}) only to refine the joined value environment, and then discards
 * it. This prevents the symbolic component from accumulating loop-carried
 * bindings.
 *
 * @param <V> the abstract value type stored in the value environment
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
public class CombinationDomainLattice<V extends Lattice<V>> implements ValueLattice<CombinationDomainLattice<V>> {

	/**
	 * Strategy for deriving an abstract value of type {@code V} from a symbolic
	 * expression. Implementations handle all expression shapes:
	 * {@link Constant}, {@link SymbolicVariable}, {@link Identifier} (looked up
	 * in {@code env}), and {@link BinaryExpression} (evaluated recursively
	 * using the domain's arithmetic).
	 *
	 * @param <V> the abstract value type
	 */
	@FunctionalInterface
	public interface ExpressionEvaluator<V extends Lattice<V>> {

		/**
		 * Derives the abstract value for {@code expr}.
		 *
		 * @param expr the symbolic expression to evaluate
		 * @param env  the current abstract environment, used to resolve plain
		 *                 {@link Identifier} nodes
		 * @param sym  the symbolic domain state, used to resolve
		 *                 {@link SymbolicVariable} nodes via path-condition
		 *                 constraints; may be {@code null}
		 *
		 * @return the derived abstract value, or {@code env.lattice.top()} when
		 *             the expression cannot be evaluated precisely
		 */
		V evaluate(SymbolicExpression expr, ValueEnvironment<V> env, SymbolicDomainLattice sym);
	}

	/**
	 * The symbolic component, tracking exact linear combinations of
	 * {@link SymbolicVariable} instances for each program variable.
	 */
	private final SymbolicDomainLattice symbolic;

	/**
	 * The value environment component, recording the abstract value (e.g.,
	 * sign, interval) of each program variable. Kept consistent with the
	 * symbolic component via {@link #refineEnvFromSymbolic}.
	 */
	private final ValueEnvironment<V> env;

	/**
	 * The expression evaluator strategy that derives values of type {@code V}
	 * from symbolic expressions. Excluded from {@link #equals} and
	 * {@link #hashCode}.
	 */
	private final ExpressionEvaluator<V> evaluator;

	/**
	 * The value environment at the entry of the current large-statement, i.e.,
	 * the last time the symbolic component was reset to top. Identifiers
	 * occurring in symbolic expressions denote their values at block entry, so
	 * symbolic expressions must be evaluated against this environment rather
	 * than the current one (which may already reflect assignments performed
	 * inside the block). Not part of the printed representation.
	 */
	private final ValueEnvironment<V> entryEnv;

	/**
	 * The iterates of the enclosing loops, indexed by iteration number, or
	 * {@code null} if this element is not partitioned. The abstract semantics
	 * of a Kleene star is the join of its iterates, {@code ⦇(c)*⦈a = ⊔{(⦇c⦈)^n
	 * a | n ∈ ℕ}}: to compute it on the loop of the control flow graph, without
	 * joining the iterates at the loop head, the abstract states reached after
	 * a different number of iterations are kept apart (see
	 * {@link CombinationDomain#assume}), and they are joined when the loop is
	 * exited. A partitioned element stands for the join of its iterates, which
	 * are non-bottom and not partitioned; its other components hold such join.
	 */
	private final SortedMap<Integer, CombinationDomainLattice<V>> iterates;

	/**
	 * A function from lattice elements to lattice elements that might throw a
	 * {@link SemanticException}, applied to each iterate of a partitioned
	 * element by {@link CombinationDomainLattice#mapIterates}.
	 *
	 * @param <V> the abstract value type
	 */
	@FunctionalInterface
	public interface IterateFunction<V extends Lattice<V>> {

		/**
		 * Applies this function to an iterate.
		 *
		 * @param iterate the iterate, not partitioned
		 *
		 * @return the result
		 *
		 * @throws SemanticException if an error occurs during the computation
		 */
		CombinationDomainLattice<V> apply(CombinationDomainLattice<V> iterate) throws SemanticException;
	}

	/**
	 * Builds a {@link CombinationDomainLattice} whose symbolic and value
	 * components are both top.
	 *
	 * @param evaluator       the expression evaluator strategy
	 * @param latticeTemplate a representative instance used to seed empty
	 *                            {@link ValueEnvironment}s
	 */
	public CombinationDomainLattice(ExpressionEvaluator<V> evaluator, V latticeTemplate) {
		this(new SymbolicDomainLattice(),
				new ValueEnvironment<>(latticeTemplate),
				evaluator);
	}

	/**
	 * Builds a combination domain lattice element from all three components.
	 *
	 * @param symbolic  the symbolic component
	 * @param env       the value environment component
	 * @param evaluator the expression evaluator strategy
	 */
	public CombinationDomainLattice(SymbolicDomainLattice symbolic, ValueEnvironment<V> env,
			ExpressionEvaluator<V> evaluator) {
		this(symbolic, env, env, evaluator);
	}

	/**
	 * Builds a combination domain lattice element, also recording the value
	 * environment at the entry of the current large-statement.
	 *
	 * @param symbolic  the symbolic component
	 * @param env       the value environment component
	 * @param entryEnv  the value environment at block entry
	 * @param evaluator the expression evaluator strategy
	 */
	public CombinationDomainLattice(SymbolicDomainLattice symbolic, ValueEnvironment<V> env,
			ValueEnvironment<V> entryEnv, ExpressionEvaluator<V> evaluator) {
		this.symbolic = symbolic;
		this.env = env;
		this.entryEnv = entryEnv == null ? env : entryEnv;
		this.evaluator = evaluator;
		this.iterates = null;
	}

	private CombinationDomainLattice(CombinationDomainLattice<V> join,
			SortedMap<Integer, CombinationDomainLattice<V>> iterates) {
		this.symbolic = join.symbolic;
		this.env = join.env;
		this.entryEnv = join.entryEnv;
		this.evaluator = join.evaluator;
		this.iterates = iterates;
	}

	/**
	 * Builds the element standing for the join of the given iterates. Bottom
	 * iterates, and iterates equal to an iterate with a smaller iteration
	 * number, are discarded; if no iterate is left, the result is
	 * {@code bottom}, and if only iterate {@code 0} is left, the result is that
	 * iterate (not partitioned).
	 *
	 * @param iterates the iterates, indexed by iteration number, not
	 *                     partitioned
	 * @param bottom   the bottom element
	 *
	 * @return the partitioned element
	 *
	 * @throws SemanticException if an error occurs during the computation
	 */
	private static <V extends Lattice<V>> CombinationDomainLattice<V> ofIterates(
			SortedMap<Integer, CombinationDomainLattice<V>> iterates, CombinationDomainLattice<V> bottom)
			throws SemanticException {
		SortedMap<Integer, CombinationDomainLattice<V>> parts = new TreeMap<>();
		for (Map.Entry<Integer, CombinationDomainLattice<V>> e : iterates.entrySet())
			// an iterate equal to a previous one does not change the join
			if (!e.getValue().isBottom() && !parts.containsValue(e.getValue()))
				parts.put(e.getKey(), e.getValue());
		if (parts.isEmpty())
			return bottom;
		if (parts.size() == 1 && parts.containsKey(0))
			return parts.get(0);
		CombinationDomainLattice<V> join = null;
		for (CombinationDomainLattice<V> part : parts.values())
			join = join == null ? part : join.lubIterate(part);
		return new CombinationDomainLattice<>(join, parts);
	}

	/**
	 * Yields {@code true} if this element is partitioned by loop iterates.
	 *
	 * @return whether this element is partitioned
	 */
	public boolean isPartitioned() {
		return iterates != null;
	}

	/**
	 * Returns the iterates of this element, indexed by iteration number. An
	 * element that is not partitioned has the only iterate {@code 0}, itself.
	 *
	 * @return the iterates of this element
	 */
	public SortedMap<Integer, CombinationDomainLattice<V>> getIterates() {
		if (iterates != null)
			return iterates;
		SortedMap<Integer, CombinationDomainLattice<V>> single = new TreeMap<>();
		single.put(0, this);
		return single;
	}

	/**
	 * Applies {@code f} to each iterate of this element.
	 *
	 * @param f the function to apply
	 *
	 * @return the element whose iterates are the results of {@code f}
	 *
	 * @throws SemanticException if an error occurs during the computation
	 */
	public CombinationDomainLattice<V> mapIterates(IterateFunction<V> f) throws SemanticException {
		if (iterates == null)
			return f.apply(this);
		SortedMap<Integer, CombinationDomainLattice<V>> result = new TreeMap<>();
		for (Map.Entry<Integer, CombinationDomainLattice<V>> e : iterates.entrySet())
			result.put(e.getKey(), f.apply(e.getValue()));
		return ofIterates(result, bottom());
	}

	/**
	 * Starts a new iteration of a loop: iterate {@code n} becomes iterate
	 * {@code n + 1}. Iterates beyond {@code max} are joined into iterate
	 * {@code max}, from which the standard loop fixpoint is computed, so that
	 * the analysis terminates when the loop guard does not eventually fail.
	 *
	 * @param max the maximum iteration number
	 *
	 * @return the shifted element
	 *
	 * @throws SemanticException if an error occurs during the computation
	 */
	public CombinationDomainLattice<V> shiftIterates(int max) throws SemanticException {
		if (isBottom())
			return this;
		SortedMap<Integer, CombinationDomainLattice<V>> result = new TreeMap<>();
		for (Map.Entry<Integer, CombinationDomainLattice<V>> e : getIterates().entrySet()) {
			int n = Math.min(e.getKey() + 1, max);
			CombinationDomainLattice<V> prev = result.get(n);
			result.put(n, prev == null ? e.getValue() : prev.lubIterate(e.getValue()));
		}
		return ofIterates(result, bottom());
	}

	/**
	 * Joins the iterates of this element, when a loop is exited.
	 *
	 * @return the join of the iterates of this element, not partitioned
	 */
	public CombinationDomainLattice<V> joinIterates() {
		if (iterates == null)
			return this;
		return new CombinationDomainLattice<>(symbolic, env, entryEnv, evaluator);
	}

	/**
	 * Returns the value environment at the entry of the current
	 * large-statement.
	 *
	 * @return the block-entry value environment
	 */
	public ValueEnvironment<V> getEntryEnv() {
		return entryEnv;
	}

	@Override
	public CombinationDomainLattice<V> store(Identifier target, Identifier source) throws SemanticException {
		if (iterates != null)
			return mapIterates(part -> part.store(target, source));
		return new CombinationDomainLattice<>(
				symbolic.store(target, source),
				env.store(target, source),
				entryEnv.store(target, source),
				evaluator);
	}

	@Override
	public boolean knowsIdentifier(Identifier id) {
		return symbolic.knowsIdentifier(id) || env.knowsIdentifier(id);
	}

	@Override
	public CombinationDomainLattice<V> forgetIdentifier(Identifier id, ProgramPoint pp) throws SemanticException {
		if (iterates != null)
			return mapIterates(part -> part.forgetIdentifier(id, pp));
		return new CombinationDomainLattice<>(
				symbolic.forgetIdentifier(id, pp),
				env.forgetIdentifier(id, pp),
				entryEnv.forgetIdentifier(id, pp),
				evaluator);
	}

	@Override
	public CombinationDomainLattice<V> forgetIdentifiersIf(Predicate<Identifier> test, ProgramPoint pp)
			throws SemanticException {
		if (iterates != null)
			return mapIterates(part -> part.forgetIdentifiersIf(test, pp));
		return new CombinationDomainLattice<>(
				symbolic.forgetIdentifiersIf(test, pp),
				env.forgetIdentifiersIf(test, pp),
				entryEnv.forgetIdentifiersIf(test, pp),
				evaluator);
	}

	@Override
	public CombinationDomainLattice<V> forgetIdentifiers(Iterable<Identifier> ids, ProgramPoint pp)
			throws SemanticException {
		if (iterates != null)
			return mapIterates(part -> part.forgetIdentifiers(ids, pp));
		return new CombinationDomainLattice<>(
				symbolic.forgetIdentifiers(ids, pp),
				env.forgetIdentifiers(ids, pp),
				entryEnv.forgetIdentifiers(ids, pp),
				evaluator);
	}

	@Override
	public StructuredRepresentation representation() {
		if (isTop())
			return Lattice.topRepresentation();
		if (iterates != null) {
			StringBuilder sb = new StringBuilder();
			for (Map.Entry<Integer, CombinationDomainLattice<V>> e : iterates.entrySet())
				sb.append(sb.length() == 0 ? "" : "\n").append("Iteration ").append(e.getKey()).append(":\n")
						.append(e.getValue().representation());
			return new StringRepresentation(sb.toString());
		}
		String sym = symbolic == null ? "<null>" : symbolic.representation().toString();
		String values = env == null ? "<null>" : env.toString();
		return new StringRepresentation("Symbolic:\n" + sym + "\nSigns:\n" + values);
	}

	@Override
	public CombinationDomainLattice<V> pushScope(ScopeToken token, ProgramPoint pp) throws SemanticException {
		if (iterates != null)
			return mapIterates(part -> part.pushScope(token, pp));
		return new CombinationDomainLattice<>(
				symbolic.pushScope(token, pp),
				env.pushScope(token, pp),
				entryEnv.pushScope(token, pp),
				evaluator);
	}

	@Override
	public CombinationDomainLattice<V> popScope(ScopeToken token, ProgramPoint pp) throws SemanticException {
		if (iterates != null)
			return mapIterates(part -> part.popScope(token, pp));
		SymbolicDomainLattice newSymbolic = symbolic.popScope(token, pp);
		ValueEnvironment<V> newEnv = env.popScope(token, pp);
		return new CombinationDomainLattice<>(newSymbolic, newEnv, entryEnv.popScope(token, pp), evaluator);
	}

	@Override
	public boolean lessOrEqual(CombinationDomainLattice<V> other) throws SemanticException {
		if (other.isTop())
			return true;
		else if (isTop())
			return false;
		else if (isBottom())
			return true;
		else if (other.isBottom())
			return false;
		if (iterates != null || other.iterates != null) {
			SortedMap<Integer, CombinationDomainLattice<V>> others = other.getIterates();
			for (Map.Entry<Integer, CombinationDomainLattice<V>> e : getIterates().entrySet()) {
				CombinationDomainLattice<V> o = others.get(e.getKey());
				if (o == null || !e.getValue().lessOrEqual(o))
					return false;
			}
			return true;
		}
		return symbolic.lessOrEqual(other.symbolic) && env.lessOrEqual(other.env);
	}

	/**
	 * Computes the least upper bound of this element and {@code other}.
	 * <p>
	 * <strong>Symbolic policy:</strong> {@code this.symbolic} is kept fixed
	 * (pre-loop / block-entry state). {@code other.symbolic} (the block body
	 * summary) is used only for value refinement via the
	 * {@link ExpressionEvaluator}, not stored in the result.
	 * <p>
	 * <strong>Value refinement:</strong> the value environment is joined
	 * pointwise and then refined using {@code other.symbolic}.
	 */
	@Override
	public CombinationDomainLattice<V> lub(CombinationDomainLattice<V> other) throws SemanticException {
		if (this == other || isBottom() || other.isTop() || equals(other))
			return other;
		if (other.isBottom() || isTop())
			return this;
		if (iterates != null || other.iterates != null)
			return combineIterates(other, false);
		return lubIterate(other);
	}

	/**
	 * Joins, or widens, {@code this} and {@code other} iterate by iterate (see
	 * {@link #iterates}).
	 */
	private CombinationDomainLattice<V> combineIterates(CombinationDomainLattice<V> other, boolean widen)
			throws SemanticException {
		SortedMap<Integer, CombinationDomainLattice<V>> result = new TreeMap<>(getIterates());
		for (Map.Entry<Integer, CombinationDomainLattice<V>> e : other.getIterates().entrySet()) {
			CombinationDomainLattice<V> mine = result.get(e.getKey());
			result.put(e.getKey(), mine == null ? e.getValue()
					: widen ? mine.widening(e.getValue()) : mine.lubIterate(e.getValue()));
		}
		return ofIterates(result, bottom());
	}

	/**
	 * Joins two elements that are not partitioned.
	 */
	private CombinationDomainLattice<V> lubIterate(CombinationDomainLattice<V> other) throws SemanticException {
		if (this == other || isBottom() || other.isTop() || equals(other))
			return other;
		if (other.isBottom() || isTop())
			return this;
		ValueEnvironment<V> lubEnv = env.lub(other.env);
		ValueEnvironment<V> lubEntry = entryEnv.lub(other.entryEnv);
		return new CombinationDomainLattice<>(other.symbolic, this.env.isTop() ? other.env : lubEnv,
				this.env.isTop() ? other.entryEnv : lubEntry, evaluator);
	}

	/**
	 * Computes the widening of this element and {@code other}. Since the
	 * symbolic component is reset to top at every join point (preventing
	 * unbounded growth), widening is simply the result of the second iteration:
	 * {@code other} is returned directly (subject to the usual top/bottom
	 * short-circuits).
	 */
	@Override
	public CombinationDomainLattice<V> widening(CombinationDomainLattice<V> other) throws SemanticException {
		if (this == other || isBottom() || other.isTop() || equals(other))
			return other;
		if (other.isBottom() || isTop())
			return this;
		if (iterates != null || other.iterates != null)
			return combineIterates(other, true);
		return other;
	}

	@Override
	public CombinationDomainLattice<V> top() {
		return new CombinationDomainLattice<>(symbolic.top(), env.top(), evaluator);
	}

	@Override
	public CombinationDomainLattice<V> bottom() {
		return new CombinationDomainLattice<>(symbolic.bottom(), env.bottom(), evaluator);
	}

	@Override
	public boolean isTop() {
		return iterates == null && symbolic.isTop() && env.isTop();
	}

	@Override
	public boolean isBottom() {
		// the iterates of a partitioned element are not bottom
		return iterates == null && (symbolic.isBottom() || env.isBottom());
	}

	/**
	 * Re-derives the abstract value for each variable tracked in {@code sym}
	 * from its symbolic expression using {@code evaluator}, and overrides the
	 * corresponding binding in {@code base} with the derived value. If
	 * {@code sym} is top or bottom it is returned unchanged.
	 *
	 * @param <V>       the abstract value type
	 * @param sym       the symbolic state to use for refinement
	 * @param base      the value environment to refine
	 * @param evaluator the expression evaluator strategy
	 *
	 * @return the refined value environment
	 *
	 * @throws SemanticException if an error occurs during refinement
	 */
	public static <V extends Lattice<V>> ValueEnvironment<V> refineEnvFromSymbolic(
			SymbolicDomainLattice sym,
			ValueEnvironment<V> base,
			ExpressionEvaluator<V> evaluator)
			throws SemanticException {
		return refineEnvFromSymbolic(sym, base, base, evaluator);
	}

	/**
	 * Same as
	 * {@link #refineEnvFromSymbolic(SymbolicDomainLattice, ValueEnvironment, ExpressionEvaluator)},
	 * but evaluates the symbolic expressions against {@code entry}, the value
	 * environment at the entry of the current large-statement, while writing
	 * the derived values into {@code base}.
	 *
	 * @param <V>       the abstract value type
	 * @param sym       the symbolic state to use for refinement
	 * @param entry     the value environment at block entry
	 * @param base      the value environment to refine
	 * @param evaluator the expression evaluator strategy
	 *
	 * @return the refined value environment
	 *
	 * @throws SemanticException if an error occurs during refinement
	 */
	public static <V extends Lattice<V>> ValueEnvironment<V> refineEnvFromSymbolic(
			SymbolicDomainLattice sym,
			ValueEnvironment<V> entry,
			ValueEnvironment<V> base,
			ExpressionEvaluator<V> evaluator)
			throws SemanticException {
		if (sym.isTop() || sym.isBottom())
			return base;

		ValueEnvironment<V> result = base;
		for (Identifier id : sym.getKeys()) {
			SymbolicExpression expr = sym.getSymbolicExpression(id);
			if (expr == null)
				continue;
			V derived = evaluator.evaluate(expr, entry, sym);
			result = result.putState(id, derived);
		}
		return result;
	}

	// -----------------------------------------------------------------------
	// Sign-specific evaluator
	// -----------------------------------------------------------------------

	/**
	 * Returns an {@link ExpressionEvaluator} that derives {@link SignLattice}
	 * values from symbolic expressions:
	 * <ul>
	 * <li>{@link Constant} → ZERO / POS / NEG according to the numeric
	 * value;</li>
	 * <li>{@link IntvSymbolicVariable} (introduced by {@code inputIntv()}) →
	 * TOP (the sign of a value in [0, 1] is unknown without further
	 * analysis);</li>
	 * <li>{@link SymbolicVariable} → sign from the path condition: POS for
	 * {@code inputPos()}, NEG for {@code inputNeg()}, TOP for plain
	 * {@code input()};</li>
	 * <li>{@link Identifier} → looked up in the value environment;</li>
	 * <li>{@link BinaryExpression} → evaluated recursively via
	 * {@link Sign#evalBinaryExpression}.</li>
	 * </ul>
	 *
	 * @return the sign evaluator
	 */
	public static ExpressionEvaluator<SignLattice> signEvaluator() {
		return CombinationDomainLattice::deriveSign;
	}

	private static SignLattice deriveSign(
			SymbolicExpression expr,
			ValueEnvironment<SignLattice> env,
			SymbolicDomainLattice sym) {
		if (expr instanceof Constant) {
			Object val = ((Constant) expr).getValue();
			if (val instanceof Number) {
				float v = ((Number) val).floatValue();
				return v > 0 ? SignLattice.POS : v < 0 ? SignLattice.NEG : SignLattice.ZERO;
			}
			return SignLattice.TOP;
		}

		// inputs bounded by the path condition (see
		// CombinationDomain#abstraction)
		if (expr instanceof SymbolicVariable && env != null && env.knowsIdentifier((Identifier) expr))
			return env.getState((Identifier) expr);

		if (expr instanceof IntvSymbolicVariable)
			return SignLattice.TOP;

		if (expr instanceof SymbolicVariable) {
			if (sym != null)
				return sym.getSignOf((SymbolicVariable) expr);
			return SignLattice.POS;
		}

		if (expr instanceof Identifier) {
			if (env != null)
				return env.getState((Identifier) expr);
			return SignLattice.TOP;
		}

		if (expr instanceof BinaryExpression) {
			BinaryExpression bin = (BinaryExpression) expr;
			SignLattice left = deriveSign(bin.getLeft(), env, sym);
			SignLattice right = deriveSign(bin.getRight(), env, sym);
			if (bin.getOperator() instanceof NumericMax) {
				if (left.isZero()) {
					if (right.isNegative() || right.isZero())
						return SignLattice.ZERO;
					if (right.isPositive())
						return SignLattice.POS;
					return SignLattice.TOP;
				}
				if (right.isZero()) {
					if (left.isNegative() || left.isZero())
						return SignLattice.ZERO;
					if (left.isPositive())
						return SignLattice.POS;
					return SignLattice.TOP;
				}
				if (left.isPositive() && right.isPositive())
					return SignLattice.POS;
				return SignLattice.TOP;
			}
			// SignDomain fixes LiSA's Sign on top operands
			return new SignDomain().evalBinaryExpression(bin, left, right, null, null);
		}

		return SignLattice.TOP;
	}

	// -----------------------------------------------------------------------
	// Interval evaluator
	// -----------------------------------------------------------------------

	/**
	 * Returns an {@link ExpressionEvaluator} that derives
	 * {@link DecimalInterval} values from symbolic expressions:
	 * <ul>
	 * <li>{@link Constant} → singleton interval {@code [n, n]}, supporting
	 * {@code Integer}, {@code Double}, {@code Float}, and {@code Long}
	 * constants;</li>
	 * <li>{@link IntvSymbolicVariable} (introduced by {@code inputIntv()}) →
	 * {@code [0, 1]} directly;</li>
	 * <li>{@link SymbolicVariable} → interval derived from the path condition:
	 * {@code [1, +∞]} for {@code inputPos()}, {@code [-∞, -1]} for
	 * {@code inputNeg()}, {@code [0, 0]} for zero-constrained, TOP
	 * otherwise;</li>
	 * <li>{@link Identifier} → looked up in the value environment;</li>
	 * <li>{@link BinaryExpression} → evaluated recursively via
	 * {@link DecimalDomain#evalBinaryExpression}.</li>
	 * </ul>
	 *
	 * @return the decimal interval evaluator
	 */
	public static ExpressionEvaluator<DecimalInterval> intervalEvaluator() {
		return CombinationDomainLattice::deriveDecimalInterval;
	}

	private static DecimalInterval deriveDecimalInterval(
			SymbolicExpression expr,
			ValueEnvironment<DecimalInterval> env,
			SymbolicDomainLattice sym) {
		if (expr instanceof Constant)
			return new DecimalDomain().evalConstant((Constant) expr, null, null);

		// inputs bounded by the path condition (see
		// CombinationDomain#abstraction)
		if (expr instanceof SymbolicVariable && env != null && env.knowsIdentifier((Identifier) expr))
			return env.getState((Identifier) expr);

		if (expr instanceof IntvSymbolicVariable)
			return new DecimalInterval(0.0, 1.0);

		if (expr instanceof SymbolicVariable) {
			if (sym != null)
				return signToDecimalInterval(sym.getSignOf((SymbolicVariable) expr));
			return DecimalInterval.TOP;
		}

		if (expr instanceof Identifier) {
			if (env != null)
				return env.getState((Identifier) expr);
			return DecimalInterval.TOP;
		}

		if (expr instanceof BinaryExpression) {
			BinaryExpression bin = (BinaryExpression) expr;
			DecimalInterval left = deriveDecimalInterval(bin.getLeft(), env, sym);
			DecimalInterval right = deriveDecimalInterval(bin.getRight(), env, sym);
			return new DecimalDomain().evalBinaryExpression(bin, left, right, null, null);
		}

		return DecimalInterval.TOP;
	}

	private static DecimalInterval signToDecimalInterval(SignLattice sign) {
		if (sign.isBottom())
			return DecimalInterval.BOTTOM;
		if (sign.isPositive())
			return new DecimalInterval(new MathNumber(1.0), MathNumber.PLUS_INFINITY);
		if (sign.isNegative())
			return new DecimalInterval(MathNumber.MINUS_INFINITY, new MathNumber(-1.0));
		if (sign.isZero())
			return DecimalInterval.ZERO;
		return DecimalInterval.TOP;
	}

	/**
	 * Returns the symbolic component of this lattice element.
	 *
	 * @return the symbolic domain lattice
	 */
	public SymbolicDomainLattice getSymbolic() {
		return symbolic;
	}

	/**
	 * Returns the value environment component of this lattice element.
	 *
	 * @return the value environment
	 */
	public ValueEnvironment<V> getEnv() {
		return env;
	}

	/**
	 * Returns the expression evaluator strategy used by this lattice element.
	 *
	 * @return the expression evaluator
	 */
	public ExpressionEvaluator<V> getEvaluator() {
		return evaluator;
	}

	@Override
	public int hashCode() {
		return Objects.hash(env, symbolic, entryEnv, iterates);
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (obj == null)
			return false;
		if (getClass() != obj.getClass())
			return false;
		CombinationDomainLattice<?> other = (CombinationDomainLattice<?>) obj;
		return Objects.equals(env, other.env)
				&& Objects.equals(symbolic, other.symbolic)
				&& Objects.equals(entryEnv, other.entryEnv)
				&& Objects.equals(iterates, other.iterates);
	}
}
