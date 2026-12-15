package it.unipr.analysis;

/**
 * The kinds of non-deterministic input of REG. The symbolic domain adds the
 * constraint of the kind to the path condition.
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
public enum InputKind {

	/**
	 * {@code input()}: any value.
	 */
	ANY("input"),

	/**
	 * {@code inputPos()}: a value {@code > 0}.
	 */
	POS("inputPos"),

	/**
	 * {@code inputNeg()}: a value {@code < 0}.
	 */
	NEG("inputNeg"),

	/**
	 * {@code inputIntv()}: a value in {@code [0, 1]}.
	 */
	INTV("inputIntv");

	private final String construct;

	/**
	 * Builds a kind.
	 *
	 * @param construct the name of the REG construct
	 */
	InputKind(String construct) {
		this.construct = construct;
	}

	/**
	 * Yields the name of the REG construct.
	 *
	 * @return the name of the construct
	 */
	public String getConstruct() {
		return construct;
	}
}
