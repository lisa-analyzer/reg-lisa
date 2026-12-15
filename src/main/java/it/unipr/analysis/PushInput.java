package it.unipr.analysis;

import it.unive.lisa.program.cfg.CodeLocation;
import it.unive.lisa.symbolic.value.PushAny;
import it.unive.lisa.type.Type;
import java.util.Objects;

/**
 * The value of a non-deterministic input: a {@link PushAny} that records the
 * {@link InputKind} of the input.
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
public class PushInput extends PushAny {

	private final InputKind kind;

	/**
	 * Builds the value of an input.
	 *
	 * @param type     the static type of the value
	 * @param location the location of the input
	 * @param kind     the kind of the input
	 */
	public PushInput(Type type, CodeLocation location, InputKind kind) {
		super(type, location);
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
	public int hashCode() {
		return Objects.hash(super.hashCode(), kind);
	}

	@Override
	public boolean equals(Object obj) {
		return super.equals(obj) && kind == ((PushInput) obj).kind;
	}
}
