package it.unipr.cfg;

import it.unipr.analysis.InputKind;
import it.unipr.analysis.PushInput;
import it.unive.lisa.analysis.AbstractDomain;
import it.unive.lisa.analysis.AbstractLattice;
import it.unive.lisa.analysis.AnalysisState;
import it.unive.lisa.analysis.SemanticException;
import it.unive.lisa.analysis.StatementStore;
import it.unive.lisa.interprocedural.InterproceduralAnalysis;
import it.unive.lisa.lattices.ExpressionSet;
import it.unive.lisa.program.cfg.CFG;
import it.unive.lisa.program.cfg.CodeLocation;
import it.unive.lisa.program.cfg.statement.Expression;
import it.unive.lisa.program.cfg.statement.NaryExpression;
import it.unive.lisa.program.cfg.statement.Statement;

/**
 * A non-deterministic input of REG ({@code input()}, {@code inputPos()},
 * {@code inputNeg()} or {@code inputIntv()}), which pushes a {@link PushInput}
 * of its {@link InputKind}.
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
public class InputExpression extends NaryExpression {

	private final InputKind kind;

	/**
	 * Builds an input.
	 *
	 * @param cfg      the cfg containing the input
	 * @param location the location of the input
	 * @param kind     the kind of the input
	 */
	public InputExpression(CFG cfg, CodeLocation location, InputKind kind) {
		super(cfg, location, kind.getConstruct(), new Expression[0]);
		this.kind = kind;
	}

	@Override
	public String toString() {
		return kind.getConstruct() + "()";
	}

	@Override
	protected int compareSameClassAndParams(Statement o) {
		return kind.compareTo(((InputExpression) o).kind);
	}

	@Override
	public <A extends AbstractLattice<A>, D extends AbstractDomain<A>> AnalysisState<A> forwardSemanticsAux(
			InterproceduralAnalysis<A, D> interprocedural, AnalysisState<A> state, ExpressionSet[] params,
			StatementStore<A> expressions) throws SemanticException {
		return interprocedural.getAnalysis().smallStepSemantics(state,
				new PushInput(getProgram().getTypes().getIntegerType(), getLocation(), kind), this);
	}
}
