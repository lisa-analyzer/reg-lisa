import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import it.unipr.analysis.CombinationDomain;
import it.unipr.analysis.CombinationDomainLattice;
import it.unipr.analysis.DecimalInterval;
import it.unipr.analysis.LoopHeads;
import it.unipr.frontend.reg.RegLiSAFrontend;
import it.unive.lisa.LiSA;
import it.unive.lisa.analysis.AbstractDomain;
import it.unive.lisa.analysis.AbstractLattice;
import it.unive.lisa.analysis.AnalyzedCFG;
import it.unive.lisa.analysis.Lattice;
import it.unive.lisa.analysis.SimpleAbstractDomain;
import it.unive.lisa.analysis.heap.MonolithicHeap;
import it.unive.lisa.analysis.nonrelational.value.ValueEnvironment;
import it.unive.lisa.analysis.types.InferredTypes;
import it.unive.lisa.checks.semantic.SemanticCheck;
import it.unive.lisa.checks.semantic.SemanticTool;
import it.unive.lisa.conf.LiSAConfiguration;
import it.unive.lisa.interprocedural.ModularWorstCaseAnalysis;
import it.unive.lisa.interprocedural.callgraph.RTACallGraph;
import it.unive.lisa.lattices.SimpleAbstractState;
import it.unive.lisa.program.Program;
import it.unive.lisa.program.cfg.CFG;
import it.unive.lisa.program.cfg.edge.Edge;
import it.unive.lisa.program.cfg.edge.FalseEdge;
import it.unive.lisa.program.cfg.statement.Ret;
import it.unive.lisa.program.cfg.statement.Statement;
import it.unive.lisa.symbolic.value.Identifier;
import it.unive.lisa.util.numeric.MathNumber;
import it.unive.lisa.util.numeric.MathNumberConversionException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.Test;

/**
 * Runs the examples of the paper with the standard abstract semantics of
 * regular commands ({@code ⦇·⦈♭}, abstracting after each statement) and with
 * the abstract semantics on large-statements ({@code ⦇·⦈♯}, executing
 * large-statements symbolically), on the same abstract domain. At the exit of
 * the program, it reports the value of each variable in the two analyses, and
 * whether the symbolic one is more precise than or as precise as the standard
 * one, deciding it on the abstract values by {@link Lattice#lessOrEqual}: it
 * fails if the symbolic value of some variable is not below the standard one
 * (the paper proves {@code ⦇c⦈♯a ⊑ ⦇c⦈♭a}). The programs are the ones of
 * {@link SymbolicTest#testSigns} and {@link SymbolicTest#testNN}, and the
 * reports are written to
 * {@code reglisa-outputs/symbolic/<example>-comparison.txt}.
 */
public class PaperExamplesTest {

	private static final String PROGRAMS = "reglisa-testcases/symbolic/";

	private static final String OUTPUTS = "reglisa-outputs/symbolic/";

	/**
	 * The sign example, on the reduced sign domain {@code {⊤, 0+, -, ⊥}}.
	 */
	@Test
	public void testSigns() throws Exception {
		compare("signs", "reduced signs", CombinationDomain.forReducedSign());
	}

	/**
	 * The recurrent neural network example, on intervals.
	 */
	@Test
	public void testNN() throws Exception {
		compare("NN", "intervals", CombinationDomain.forInterval());
	}

	/**
	 * Swapping two variables without a temporary one, three times, on
	 * intervals: the loop body is exact when executed symbolically
	 * ({@code a ↦ b}, {@code b ↦ a}), while abstracting after each statement
	 * loses the relation between {@code a} and {@code b} at each step.
	 */
	@Test
	public void testSwap() throws Exception {
		compare("swap", "intervals", CombinationDomain.forInterval());
	}

	/**
	 * Analyzes the example {@code name} with the standard semantics and with
	 * the semantics on large-statements, writes the report of the values at the
	 * exit of the program, and checks that the symbolic value of each variable
	 * is below the standard one.
	 */
	private static <V extends Lattice<V>> void compare(
			String name,
			String domainName,
			CombinationDomain<V> domain)
			throws Exception {
		Map<String, V> standard = analyze(name, "standard", domain.standard());
		Map<String, V> symbolic = analyze(name, "symbolic", domain);
		assertEquals("The two analyses track different variables", standard.keySet(), symbolic.keySet());

		StringBuilder report = new StringBuilder();
		report.append("Paper example '").append(name).append("' on ").append(domainName)
				.append(": values at the exit of the program\n\n");
		report.append(String.format("%-10s %-22s %-22s %s%n", "variable", "standard", "symbolic", "comparison"));
		List<String> failures = new ArrayList<>();
		for (String var : standard.keySet()) {
			V std = standard.get(var);
			V sym = symbolic.get(var);
			boolean symBelow = sym.lessOrEqual(std);
			boolean stdBelow = std.lessOrEqual(sym);
			String verdict;
			if (symBelow && stdBelow)
				verdict = "equal";
			else if (symBelow)
				verdict = "symbolic better";
			else {
				verdict = stdBelow ? "STANDARD BETTER" : "INCOMPARABLE";
				failures.add(var);
			}
			report.append(String.format("%-10s %-22s %-22s %s%n", var, show(std), show(sym), verdict));
		}
		System.out.println(report);
		// next to the folder of the example, which SymbolicTest deletes and
		// rewrites
		Path out = Paths.get(OUTPUTS, name + "-comparison.txt");
		Files.createDirectories(out.getParent());
		Files.write(out, report.toString().getBytes(StandardCharsets.UTF_8));

		assertTrue("The symbolic value is not below the standard one on " + failures + ":\n" + report,
				failures.isEmpty());
	}

	/**
	 * Runs the analysis of the example {@code name} with {@code domain}, and
	 * yields the value of each variable at the exit of the program.
	 */
	@SuppressWarnings("unchecked")
	private static <V extends Lattice<V>> Map<String, V> analyze(
			String name,
			String mode,
			CombinationDomain<V> domain)
			throws Exception {
		Program program = RegLiSAFrontend.processFile(PROGRAMS + name + "/example.reg");
		ExitCollector<?, ?> exits = new ExitCollector<>();
		LiSAConfiguration conf = new LiSAConfiguration();
		conf.analysis = new SimpleAbstractDomain<>(new MonolithicHeap(), domain, new InferredTypes());
		conf.callGraph = new RTACallGraph();
		conf.interproceduralAnalysis = new ModularWorstCaseAnalysis<>();
		conf.useWideningPoints = false;
		conf.wideningThreshold = 0;
		conf.semanticChecks.add(exits);
		new LiSA(conf).run(program);

		ValueEnvironment<V> exit = null;
		for (AbstractLattice<?> state : exits.states) {
			CombinationDomainLattice<
					V> value = (CombinationDomainLattice<V>) ((SimpleAbstractState<?, ?, ?>) state).valueState;
			ValueEnvironment<V> env = value.joinIterates().getEnv();
			exit = exit == null ? env : exit.lub(env);
		}
		assertNotNull("No exit of the program reached in the " + mode + " analysis of " + name, exit);

		Map<String, V> result = new TreeMap<>();
		if (exit.isBottom())
			return result;
		for (Identifier id : exit.getKeys())
			result.put(id.getName(), exit.getState(id));
		return result;
	}

	/**
	 * Yields {@code true} if {@code ret} is an exit of the program, i.e., it is
	 * not reached only when a guard {@code (b ?)} does not hold: the frontend
	 * links the false edge of such a guard to a {@link Ret}, while in regular
	 * commands that execution is blocked. The false edge of the guard of a
	 * Kleene star is the exit of the loop instead.
	 */
	private static boolean isProgramExit(
			CFG cfg,
			Statement ret) {
		for (Edge in : cfg.getIngoingEdges(ret))
			if (!(in instanceof FalseEdge) || LoopHeads.isLoopHead(in.getSource()))
				return true;
		return false;
	}

	/**
	 * Formats an abstract value, writing intervals with their bounds in plain
	 * notation (e.g., {@code [3, 7.5]}).
	 */
	private static String show(
			Lattice<?> value) {
		if (value == null)
			return "-";
		if (value.isBottom())
			return "⊥";
		if (value.isTop())
			return "⊤";
		if (value instanceof DecimalInterval) {
			DecimalInterval i = (DecimalInterval) value;
			return "[" + show(i.getLow()) + ", " + show(i.getHigh()) + "]";
		}
		return value.toString();
	}

	private static String show(
			MathNumber n) {
		if (n.isMinusInfinity())
			return "-∞";
		if (n.isPlusInfinity())
			return "+∞";
		BigDecimal d;
		try {
			d = BigDecimal.valueOf(n.toDouble()).stripTrailingZeros();
		} catch (MathNumberConversionException e) {
			return n.toString();
		}
		return d.scale() < 0 ? d.setScale(0).toPlainString() : d.toPlainString();
	}

	/**
	 * Collects the abstract states at the exits of the program (see
	 * {@link #isProgramExit}).
	 */
	private static class ExitCollector<A extends AbstractLattice<A>, D extends AbstractDomain<A>>
			implements
			SemanticCheck<A, D> {

		private final List<A> states = new ArrayList<>();

		@Override
		public boolean visit(
				SemanticTool<A, D> tool,
				CFG graph,
				Statement node) {
			if (node instanceof Ret && isProgramExit(graph, node))
				for (AnalyzedCFG<A> result : tool.getResultOf(graph))
					states.add(result.getAnalysisStateAfter(node).getExecutionState());
			return true;
		}
	}
}
