package it.unipr.analysis;

import it.unive.lisa.analysis.SemanticException;
import it.unive.lisa.analysis.SemanticOracle;
import it.unive.lisa.analysis.value.ValueDomain;
import it.unive.lisa.lattices.ExpressionSet;
import it.unive.lisa.lattices.GenericMapLattice;
import it.unive.lisa.lattices.numeric.SignLattice;
import it.unive.lisa.program.SyntheticLocation;
import it.unive.lisa.program.cfg.ProgramPoint;
import it.unive.lisa.symbolic.SymbolicExpression;
import it.unive.lisa.symbolic.value.BinaryExpression;
import it.unive.lisa.symbolic.value.Constant;
import it.unive.lisa.symbolic.value.Identifier;
import it.unive.lisa.symbolic.value.PushAny;
import it.unive.lisa.symbolic.value.UnaryExpression;
import it.unive.lisa.symbolic.value.ValueExpression;
import it.unive.lisa.symbolic.value.Variable;
import it.unive.lisa.symbolic.value.operator.ComparisonOperator;
import it.unive.lisa.symbolic.value.operator.binary.BinaryOperator;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonEq;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonGe;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonGt;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonLe;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonLt;
import it.unive.lisa.symbolic.value.operator.binary.ComparisonNe;
import it.unive.lisa.symbolic.value.operator.binary.LogicalAnd;
import it.unive.lisa.symbolic.value.operator.binary.NumericMax;
import it.unive.lisa.symbolic.value.operator.binary.NumericNonOverflowingAdd;
import it.unive.lisa.symbolic.value.operator.binary.NumericNonOverflowingDiv;
import it.unive.lisa.symbolic.value.operator.binary.NumericNonOverflowingMul;
import it.unive.lisa.symbolic.value.operator.binary.NumericNonOverflowingSub;
import it.unive.lisa.type.Untyped;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A symbolic abstract domain that tracks, for each program variable, a symbolic
 * expression representing its value in terms of fresh symbolic variables
 * introduced at {@code input()} call sites. The symbolic state is stored as a
 * functional lattice mapping each {@link Identifier} to an
 * {@link ExpressionSet} containing its symbolic representative. Arithmetic
 * expressions are simplified to a canonical linear-combination form via
 * {@link #simplify(SymbolicExpression)}.
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
public class SymbolicAbstractDomain implements ValueDomain<SymbolicDomainLattice> {

	/**
	 * Simplifies a path condition expression by:
	 * <ul>
	 * <li>normalizing each comparison (see {@link #normalizeAtom});</li>
	 * <li>removing {@code true} leaves from conjunctions;</li>
	 * <li>for each variable, keeping only the strictest lower bound
	 * ({@code var > k} with largest {@code k}) and the strictest upper bound
	 * ({@code var < k} with smallest {@code k});</li>
	 * <li>returning a {@code false} constant when a contradiction is detected
	 * ({@code var > lb} and {@code var < ub} with {@code lb >= ub}).</li>
	 * </ul>
	 *
	 * @param pc the raw path condition to simplify
	 *
	 * @return the simplified path condition
	 */
	private SymbolicExpression simplifyPathCondition(SymbolicExpression pc) {
		List<SymbolicExpression> flat = new ArrayList<>();
		flattenAnd(pc, flat);
		flat.replaceAll(this::normalizeAtom);

		// Remove "true" leaves
		flat.removeIf(c -> c instanceof Constant && Boolean.TRUE.equals(((Constant) c).getValue()));
		// A "false" leaf makes the whole conjunction false
		if (flat.stream().anyMatch(GuardNormalizer::isFalse))
			return new Constant(Untyped.INSTANCE, false, SyntheticLocation.INSTANCE);

		if (flat.isEmpty())
			return SymbolicDomainLattice.TRUE;

		List<SymbolicExpression> result = simplifyComparisons(flat);
		if (result == null)
			return new Constant(Untyped.INSTANCE, false, SyntheticLocation.INSTANCE);
		if (result.isEmpty())
			return SymbolicDomainLattice.TRUE;

		// Rebuild conjunction in deterministic order
		result.sort((a, b) -> a.toString().compareTo(b.toString()));
		SymbolicExpression out = result.get(0);
		for (int i = 1; i < result.size(); i++)
			out = new BinaryExpression(Untyped.INSTANCE, out, result.get(i),
					LogicalAnd.INSTANCE, SyntheticLocation.INSTANCE);
		return out;
	}

	/**
	 * Flattens a left- or right-associative chain of {@link LogicalAnd}
	 * conjunctions into a flat list of atomic constraints.
	 *
	 * @param expr the expression to flatten
	 * @param out  the list to accumulate atomic constraints into
	 */
	private static void flattenAnd(SymbolicExpression expr, List<SymbolicExpression> out) {
		if (expr instanceof BinaryExpression) {
			BinaryExpression bin = (BinaryExpression) expr;
			if (bin.getOperator() instanceof LogicalAnd) {
				flattenAnd(bin.getLeft(), out);
				flattenAnd(bin.getRight(), out);
				return;
			}
		}
		out.add(expr);
	}

	/**
	 * Normalizes a linear comparison {@code l op r} of the path condition:
	 * <ul>
	 * <li>if {@code l - r} is a constant, the comparison is replaced by its
	 * truth value;</li>
	 * <li>if {@code l - r} is {@code c * v + k} for a single variable
	 * {@code v}, the comparison is solved for {@code v}, yielding
	 * {@code v op' -k / c}, where {@code op'} is {@code op} reversed if
	 * {@code c < 0} (e.g., {@code 5 * x < 0} becomes {@code x < 0}).</li>
	 * </ul>
	 * Other constraints, and comparisons already of the form {@code v op k},
	 * are returned unchanged.
	 *
	 * @param atom the constraint to normalize
	 *
	 * @return the normalized constraint
	 */
	private SymbolicExpression normalizeAtom(SymbolicExpression atom) {
		if (!(atom instanceof BinaryExpression))
			return atom;
		BinaryExpression bin = (BinaryExpression) atom;
		BinaryOperator op = bin.getOperator();
		if (!(op instanceof ComparisonOperator))
			return atom;
		if (bin.getLeft() instanceof Variable && bin.getRight() instanceof Constant
				&& ((Constant) bin.getRight()).getValue() instanceof Number)
			return atom;
		Optional<LinearCombination> left = toLinearCombination(bin.getLeft());
		Optional<LinearCombination> right = toLinearCombination(bin.getRight());
		if (left.isEmpty() || right.isEmpty())
			return atom;
		LinearCombination lin = left.get().sub(right.get());
		if (lin.isConstant()) {
			Boolean holds = compareWithZero(op, lin.constantTerm);
			return holds == null ? atom : new Constant(Untyped.INSTANCE, holds, SyntheticLocation.INSTANCE);
		}
		if (lin.coefficients.size() != 1)
			return atom;
		Map.Entry<Variable, Float> term = lin.coefficients.entrySet().iterator().next();
		float c = term.getValue();
		// adding 0 turns -0.0 into 0.0
		float bound = -lin.constantTerm / c + 0.0f;
		BinaryOperator solved = c > 0 ? op : GuardNormalizer.swapOperands(op);
		return new BinaryExpression(bin.getStaticType(), term.getKey(),
				new Constant(Untyped.INSTANCE, bound, SyntheticLocation.INSTANCE), solved, bin.getCodeLocation());
	}

	/**
	 * Yields the truth value of {@code k op 0}, or {@code null} if {@code op}
	 * is not a supported comparison.
	 */
	private static Boolean compareWithZero(BinaryOperator op, float k) {
		if (op instanceof ComparisonLt)
			return k < 0;
		if (op instanceof ComparisonLe)
			return k <= 0;
		if (op instanceof ComparisonGt)
			return k > 0;
		if (op instanceof ComparisonGe)
			return k >= 0;
		if (op instanceof ComparisonEq)
			return k == 0;
		if (op instanceof ComparisonNe)
			return k != 0;
		return null;
	}

	/**
	 * Processes a flat list of constraints, merging the bounds on the same
	 * variable. Returns {@code null} to signal a contradiction. Among the lower
	 * bounds on the same variable ({@code var > k} and {@code var >= k}), the
	 * strictest one is kept: the one with the largest {@code k}, and the strict
	 * one if {@code k} is the same. Analogously, among the upper bounds
	 * ({@code var < k} and {@code var <= k}), the one with the smallest
	 * {@code k} is kept, and the strict one if {@code k} is the same.
	 *
	 * @param constraints the flat list of atomic constraints
	 *
	 * @return the simplified list, or {@code null} if a contradiction is found
	 */
	private List<SymbolicExpression> simplifyComparisons(List<SymbolicExpression> constraints) {
		// for each variable: the strictest lower and upper bounds
		Map<SymbolicExpression, Bound[]> bounds = new LinkedHashMap<>();
		List<SymbolicExpression> other = new ArrayList<>();

		for (SymbolicExpression c : constraints) {
			if (c instanceof BinaryExpression) {
				BinaryExpression bin = (BinaryExpression) c;
				BinaryOperator op = bin.getOperator();
				if ((op instanceof ComparisonGt || op instanceof ComparisonGe || op instanceof ComparisonLt
						|| op instanceof ComparisonLe)
						&& bin.getRight() instanceof Constant
						&& ((Constant) bin.getRight()).getValue() instanceof Number) {
					boolean lower = op instanceof ComparisonGt || op instanceof ComparisonGe;
					Bound b = new Bound((Constant) bin.getRight(),
							op instanceof ComparisonGt || op instanceof ComparisonLt);
					Bound[] entry = bounds.computeIfAbsent(bin.getLeft(), v -> new Bound[2]);
					int i = lower ? 0 : 1;
					if (entry[i] == null || b.stricterThan(entry[i], lower))
						entry[i] = b;
					continue;
				}
			}
			if (!other.contains(c))
				other.add(c);
		}

		List<SymbolicExpression> result = new ArrayList<>(other);
		for (Map.Entry<SymbolicExpression, Bound[]> e : bounds.entrySet()) {
			SymbolicExpression var = e.getKey();
			Bound lb = e.getValue()[0];
			Bound ub = e.getValue()[1];
			if (lb != null && ub != null
					&& (lb.value() > ub.value() || (lb.value() == ub.value() && (lb.strict || ub.strict))))
				return null; // contradiction: no value between the bounds
			if (lb != null)
				result.add(new BinaryExpression(Untyped.INSTANCE, var, lb.constant,
						lb.strict ? ComparisonGt.INSTANCE : ComparisonGe.INSTANCE, SyntheticLocation.INSTANCE));
			if (ub != null)
				result.add(new BinaryExpression(Untyped.INSTANCE, var, ub.constant,
						ub.strict ? ComparisonLt.INSTANCE : ComparisonLe.INSTANCE, SyntheticLocation.INSTANCE));
		}
		return result;
	}

	/**
	 * A bound {@code k} on a variable, either strict or not.
	 */
	private static final class Bound {
		private final Constant constant;
		private final boolean strict;

		private Bound(Constant constant, boolean strict) {
			this.constant = constant;
			this.strict = strict;
		}

		private float value() {
			return ((Number) constant.getValue()).floatValue();
		}

		/**
		 * Yields {@code true} if this bound is stricter than {@code other}, as
		 * a lower bound if {@code lower} holds, as an upper bound otherwise.
		 */
		private boolean stricterThan(Bound other, boolean lower) {
			if (value() != other.value())
				return lower ? value() > other.value() : value() < other.value();
			return strict && !other.strict;
		}
	}

	/**
	 * Tries to reduce {@code expr} to a {@link LinearCombination}. Returns
	 * {@link Optional#empty()} whenever the expression is non-linear (e.g.,
	 * {@code x * y}), in which case the caller should fall back to returning
	 * the expression unchanged. This method expects a fully evaluated
	 * expression tree whose leaves are either {@link Constant} or
	 * {@link Variable} (including {@link SymbolicVariable}); it must not be
	 * called with unresolved {@link Identifier} or {@link PushAny} nodes.
	 *
	 * @param expr the symbolic expression to reduce
	 *
	 * @return an {@link Optional} containing the {@link LinearCombination}, or
	 *             {@link Optional#empty()} if the expression is non-linear or
	 *             unsupported
	 */
	Optional<LinearCombination> toLinearCombination(SymbolicExpression expr) {
		if (expr instanceof Constant) {
			Object val = ((Constant) expr).getValue();
			if (!(val instanceof Number))
				return Optional.empty();
			return Optional.of(LinearCombination.ofConstant(((Number) val).floatValue()));
		}

		if (expr instanceof Variable)
			return Optional.of(LinearCombination.ofVariable((Variable) expr));

		if (expr instanceof BinaryExpression) {
			BinaryExpression bin = (BinaryExpression) expr;
			Optional<LinearCombination> left = toLinearCombination(bin.getLeft());
			Optional<LinearCombination> right = toLinearCombination(bin.getRight());

			if (left.isEmpty() || right.isEmpty())
				return Optional.empty();

			BinaryOperator op = bin.getOperator();
			LinearCombination l = left.get();
			LinearCombination r = right.get();

			if (op == NumericNonOverflowingAdd.INSTANCE)
				return Optional.of(l.add(r));

			if (op == NumericNonOverflowingSub.INSTANCE)
				return Optional.of(l.sub(r));

			if (op == NumericNonOverflowingMul.INSTANCE) {
				if (l.isConstant())
					return Optional.of(r.scale(l.constantTerm));
				if (r.isConstant())
					return Optional.of(l.scale(r.constantTerm));
				// Non-linear (variable * variable): give up
				return Optional.empty();
			}

			if (op == NumericNonOverflowingDiv.INSTANCE) {
				if (r.isConstant() && r.constantTerm != 0)
					return Optional.of(l.divideBy(r.constantTerm));
				// Division by zero or by a non-constant: give up
				return Optional.empty();
			}
		}

		return Optional.empty();
	}

	/**
	 * Simplifies a fully evaluated symbolic expression. First attempts to
	 * reduce it to a canonical linear form via
	 * {@link #toLinearCombination(SymbolicExpression)}. When that fails,
	 * applies relu-specific simplifications for {@code max(0, inner)}
	 * expressions:
	 * <ul>
	 * <li>if {@code inner} is a non-negative constant, returns
	 * {@code inner};</li>
	 * <li>if {@code inner} is a negative constant, returns {@code 0};</li>
	 * <li>if {@code inner} is itself a relu expression (always &ge; 0), strips
	 * the outer {@code max(0, ...)}, returning {@code inner};</li>
	 * <li>if {@code state} is provided and the path condition implies
	 * {@code inner &ge; 0}, returns {@code inner};</li>
	 * <li>otherwise rebuilds {@code max(0, simplified_inner)}.</li>
	 * </ul>
	 *
	 * @param expr  the symbolic expression to simplify
	 * @param state the current symbolic state used to query the path condition
	 *                  for sign information; may be {@code null}
	 *
	 * @return the simplified expression
	 */
	/**
	 * Public entry point to the semantics-preserving simplifier: reduces
	 * {@code expr} to a canonical linear form when possible, and otherwise
	 * applies the {@code max(0, e)} simplifications justified by the path
	 * condition of {@code state}.
	 *
	 * @param expr  the symbolic expression to simplify
	 * @param state the symbolic state providing the path condition; may be
	 *                  {@code null}
	 *
	 * @return the simplified expression
	 */
	public SymbolicExpression normalize(SymbolicExpression expr, SymbolicDomainLattice state) {
		return simplify(expr, state);
	}

	private SymbolicExpression simplify(SymbolicExpression expr, SymbolicDomainLattice state) {
		Optional<LinearCombination> lc = toLinearCombination(expr);
		if (lc.isPresent())
			return lc.get().toExpression(expr.getStaticType(), expr.getCodeLocation());

		// relu simplification: max(0, inner)
		SymbolicExpression inner = extractReluInner(expr);
		if (inner != null) {
			SymbolicExpression simplifiedInner = simplify(inner, state);

			// max(0, constant) → evaluate statically
			if (simplifiedInner instanceof Constant) {
				Object val = ((Constant) simplifiedInner).getValue();
				if (val instanceof Number) {
					if (((Number) val).doubleValue() >= 0.0)
						return simplifiedInner;
					return new Constant(expr.getStaticType(), 0, expr.getCodeLocation());
				}
			}

			// max(0, relu_expr) → relu_expr, since relu_expr is already >= 0
			if (extractReluInner(simplifiedInner) != null)
				return simplifiedInner;

			// max(0, e) → e when the path condition implies e >= 0
			if (state != null) {
				SignLattice sign = state.getSignOfExpr(simplifiedInner);
				if (sign.isPositive() || sign.isZero())
					return simplifiedInner;
			}

			// Rebuild with simplified inner if it changed
			if (!simplifiedInner.equals(inner)) {
				BinaryExpression bin = (BinaryExpression) expr;
				SymbolicExpression newLeft = isZeroConstant(bin.getLeft()) ? bin.getLeft() : simplifiedInner;
				SymbolicExpression newRight = isZeroConstant(bin.getLeft()) ? simplifiedInner : bin.getRight();
				return new BinaryExpression(expr.getStaticType(), newLeft, newRight,
						NumericMax.INSTANCE, expr.getCodeLocation());
			}
		}

		// For any other binary expression, recursively simplify the children.
		// This propagates path-condition-based simplifications (e.g. stripping
		// max wrappers) through compound expressions such as 2.0 * max(0, e).
		if (expr instanceof BinaryExpression) {
			BinaryExpression bin = (BinaryExpression) expr;
			SymbolicExpression newLeft = simplify(bin.getLeft(), state);
			SymbolicExpression newRight = simplify(bin.getRight(), state);
			// compare structurally: simplify may return an equal but new
			// object, and a reference check would then loop forever
			if (!newLeft.equals(bin.getLeft()) || !newRight.equals(bin.getRight())) {
				BinaryExpression rebuilt = new BinaryExpression(
						bin.getStaticType(), newLeft, newRight,
						bin.getOperator(), bin.getCodeLocation());
				// Retry on the rebuilt expression — now linear-combination
				// simplification may succeed where it previously failed.
				return simplify(rebuilt, state);
			}
		}

		return expr;
	}

	/**
	 * Returns {@code true} if {@code expr} is a numeric zero constant.
	 */
	private static boolean isZeroConstant(SymbolicExpression expr) {
		if (!(expr instanceof Constant))
			return false;
		Object val = ((Constant) expr).getValue();
		return val instanceof Number && ((Number) val).doubleValue() == 0.0;
	}

	/**
	 * If {@code expr} matches the relu pattern {@code max(0, inner)} or
	 * {@code max(inner, 0)}, returns {@code inner}; otherwise returns
	 * {@code null}.
	 */
	private static SymbolicExpression extractReluInner(SymbolicExpression expr) {
		if (!(expr instanceof BinaryExpression))
			return null;
		BinaryExpression bin = (BinaryExpression) expr;
		if (!(bin.getOperator() instanceof NumericMax))
			return null;
		if (isZeroConstant(bin.getLeft()))
			return bin.getRight();
		if (isZeroConstant(bin.getRight()))
			return bin.getLeft();
		return null;
	}

	/**
	 * Evaluates a symbolic expression against the current symbolic state:
	 * <ol>
	 * <li>{@link Identifier} references are resolved by looking up their
	 * symbolic representative in {@link #symbolicState}; if no information is
	 * available the identifier is returned as-is.
	 * <li>{@link PushAny} nodes produce a fresh {@link SymbolicVariable} whose
	 * name is the string representation of the call-site code location.
	 * <li>{@link Constant} nodes are returned unchanged.
	 * <li>{@link BinaryExpression} nodes are evaluated recursively and then
	 * simplified to canonical form via
	 * {@link #simplify(SymbolicExpression, SymbolicDomainLattice)}.
	 * </ol>
	 *
	 * @param state the current symbolic domain state, used to resolve
	 *                  identifiers and apply path-condition-based
	 *                  simplifications
	 * @param expr  the symbolic expression to evaluate
	 *
	 * @return the evaluated and simplified symbolic expression
	 */
	public SymbolicExpression eval(SymbolicDomainLattice state, SymbolicExpression expr) {
		if (expr instanceof Identifier) {
			ExpressionSet set = state.getSymbolicState().getState((Identifier) expr);
			if (set == null || set.elements.isEmpty())
				return expr;
			return set.elements.iterator().next();
		}

		if (expr instanceof PushIntv)
			return new IntvSymbolicVariable(expr.getStaticType(),
					expr.getCodeLocation().toString(), expr.getCodeLocation());

		if (expr instanceof PushAny)
			return new SymbolicVariable(expr.getStaticType(),
					expr.getCodeLocation().toString(), expr.getCodeLocation());

		if (expr instanceof Constant)
			return expr;

		if (expr instanceof UnaryExpression) {
			UnaryExpression un = (UnaryExpression) expr;
			SymbolicExpression arg = eval(state, un.getExpression());
			return new UnaryExpression(un.getStaticType(), arg, un.getOperator(), un.getCodeLocation());
		}

		if (expr instanceof BinaryExpression) {
			BinaryExpression bin = (BinaryExpression) expr;
			// Recursively evaluate children so all identifiers/PushAny are
			// resolved
			SymbolicExpression left = eval(state, bin.getLeft());
			SymbolicExpression right = eval(state, bin.getRight());
			// Rebuild the tree with evaluated leaves, then simplify
			BinaryExpression evaluated = new BinaryExpression(
					bin.getStaticType(), left, right,
					bin.getOperator(), bin.getCodeLocation());
			return simplify(evaluated, state);
		}

		return expr;
	}

	/**
	 * Handles an assignment {@code id := expression}. The right-hand side is
	 * evaluated via {@link #eval} to produce a symbolic expression, which is
	 * stored in the symbolic state under {@code id}. When the result is a typed
	 * symbolic variable ({@link PushPos}, {@link PushNeg}, or
	 * {@link PushIntv}), the corresponding range constraint is added to the
	 * path condition. When the result is a {@code max(0, inner)} ReLU
	 * expression, path-condition sign information is used to simplify it where
	 * possible.
	 */
	@Override
	public SymbolicDomainLattice assign(SymbolicDomainLattice state, Identifier id, ValueExpression expression,
			ProgramPoint pp, SemanticOracle oracle) throws SemanticException {
		SymbolicExpression v = eval(state, expression);
		SymbolicExpression newPathCondition = state.getPathCondition();

		// Relu simplification: if v is max(0, inner), try to simplify using
		// the sign of inner recorded in the path condition.
		SymbolicExpression reluInner = extractReluInner(v);
		if (reluInner != null) {
			SignLattice innerSign = state.getSignOfExpr(reluInner);
			if (innerSign.isPositive() || innerSign.isZero()) {
				// inner >= 0, so max(0, inner) = inner
				v = reluInner;
			} else if (innerSign.isNegative()) {
				// inner < 0, so max(0, inner) = 0
				v = new Constant(v.getStaticType(), 0, v.getCodeLocation());
			}
			// Sign unknown: keep max(0, inner) as is. Assuming 'inner >= 0'
			// here
			// would discard the executions where inner is negative (unsound).
		}

		GenericMapLattice<Identifier, ExpressionSet> cpy = state.getSymbolicState().putState(id, new ExpressionSet(v));

		// If the RHS is a typed input, record the constraint(s) in the path
		// condition.
		if (v instanceof SymbolicVariable) {
			Constant zero = new Constant(Untyped.INSTANCE, 0, SyntheticLocation.INSTANCE);
			Constant one = new Constant(Untyped.INSTANCE, 1, SyntheticLocation.INSTANCE);
			SymbolicExpression constraint = null;
			if (expression instanceof PushPos)
				constraint = new BinaryExpression(Untyped.INSTANCE, v, zero, ComparisonGt.INSTANCE,
						SyntheticLocation.INSTANCE);
			else if (expression instanceof PushNeg)
				constraint = new BinaryExpression(Untyped.INSTANCE, v, zero, ComparisonLt.INSTANCE,
						SyntheticLocation.INSTANCE);
			else if (expression instanceof PushIntv) {
				// v >= 0
				SymbolicExpression geZero = new BinaryExpression(Untyped.INSTANCE, v, zero,
						ComparisonGe.INSTANCE, SyntheticLocation.INSTANCE);
				// v <= 1
				SymbolicExpression leOne = new BinaryExpression(Untyped.INSTANCE, v, one,
						ComparisonLe.INSTANCE, SyntheticLocation.INSTANCE);
				constraint = new BinaryExpression(Untyped.INSTANCE, geZero, leOne,
						LogicalAnd.INSTANCE, SyntheticLocation.INSTANCE);
			}
			if (constraint != null)
				newPathCondition = simplifyPathCondition(new BinaryExpression(
						Untyped.INSTANCE, newPathCondition, constraint,
						LogicalAnd.INSTANCE, SyntheticLocation.INSTANCE));
		}

		return new SymbolicDomainLattice(newPathCondition, cpy);
	}

	/**
	 * Advances the symbolic state past a non-assignment expression. The
	 * symbolic domain does not track expression evaluations directly, so the
	 * state is returned unchanged.
	 */
	@Override
	public SymbolicDomainLattice smallStepSemantics(SymbolicDomainLattice state, ValueExpression expression,
			ProgramPoint pp, SemanticOracle oracle) throws SemanticException {
		return state;
	}

	/**
	 * Substitutes the current symbolic store into the guard {@code guard}:
	 * every identifier is replaced by its symbolic expression, so that the
	 * result only refers to the values at the entry of the large-statement (and
	 * to the symbolic inputs). The guard is first put in negation normal form.
	 *
	 * @param state the current symbolic state
	 * @param guard the guard
	 *
	 * @return the guard evaluated symbolically in {@code state}
	 */
	public SymbolicExpression substitute(SymbolicDomainLattice state, ValueExpression guard) {
		return eval(state, GuardNormalizer.toNegationNormalForm(guard));
	}

	/**
	 * Assumes that {@code expression} holds, following the symbolic semantics
	 * of guards: {@code ⦇b?⦈⟨s_b, s_e⟩ = ⟨s_b ∧ ⦇b⦈⟨s_b, s_e⟩, s_e⟩}. The
	 * guard, evaluated symbolically in the current state (see
	 * {@link #substitute}), is conjoined to the path condition, while the
	 * symbolic store is left unchanged. The top element stands for the initial
	 * symbolic state {@code s_ι = ⟨true, [x ↦ x]⟩} of a large-statement (see
	 * {@link SymbolicDomainLattice#isTop()}). If the resulting path condition
	 * is found to be contradictory, the bottom element is returned.
	 */
	@Override
	public SymbolicDomainLattice assume(SymbolicDomainLattice state, ValueExpression expression, ProgramPoint src,
			ProgramPoint dest, SemanticOracle oracle) throws SemanticException {
		if (state.isBottom())
			return state;
		GenericMapLattice<Identifier, ExpressionSet> store = state.getSymbolicState();
		SymbolicExpression guard = substitute(state, expression);
		SymbolicExpression pc = simplifyPathCondition(new BinaryExpression(Untyped.INSTANCE,
				state.getPathCondition(), guard, LogicalAnd.INSTANCE, SyntheticLocation.INSTANCE));
		if (GuardNormalizer.isFalse(pc))
			return state.bottom();
		return new SymbolicDomainLattice(pc, store);
	}

	/**
	 * Returns the initial (top) symbolic lattice element.
	 */
	@Override
	public SymbolicDomainLattice makeLattice() {
		return new SymbolicDomainLattice();
	}
}
