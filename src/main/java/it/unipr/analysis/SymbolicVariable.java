package it.unipr.analysis;

import it.unive.lisa.program.annotations.Annotations;
import it.unive.lisa.program.cfg.CodeLocation;
import it.unive.lisa.symbolic.value.Variable;
import it.unive.lisa.type.Type;

/**
 * The symbolic value of an input, named after its location and carrying the
 * {@link InputKind} of the input.
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
public class SymbolicVariable extends Variable {

	private final InputKind kind;

	/**
	 * Builds the symbolic value of an input.
	 *
	 * @param staticType the static type of the value
	 * @param name       the name of the variable
	 * @param location   the location of the input
	 * @param kind       the kind of the input
	 */
	SymbolicVariable(
			Type staticType,
			String name,
			CodeLocation location,
			InputKind kind) {
		super(staticType, name, new Annotations(), location);
		this.kind = kind;
	}

	/**
	 * Yields the kind of the input.
	 *
	 * @return the kind
	 */
	public InputKind getKind() {
		return kind;
	}

	@Override
	public boolean canBeScoped() {
		return true;
	}

	@Override
	public String toString() {
		return super.toString() + "_sym";
	}
}
