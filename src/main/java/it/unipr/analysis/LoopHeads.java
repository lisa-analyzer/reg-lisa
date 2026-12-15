package it.unipr.analysis;

import it.unive.lisa.program.cfg.CFG;
import it.unive.lisa.program.cfg.edge.Edge;
import it.unive.lisa.program.cfg.statement.Statement;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Computes the loop heads of a control flow graph, i.e., the statements
 * {@code h} with an ingoing back edge {@code u → h}, where {@code h} dominates
 * {@code u}. In the control flow graphs built from regular commands, these are
 * the guards of the Kleene stars. Loop heads cannot be recognized just by being
 * join points with a true edge, since LiSA removes the no-op statements of the
 * control flow graph: e.g., the guard following a non-deterministic choice is a
 * join point as well. The result is cached for each control flow graph.
 *
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 */
public final class LoopHeads {

	private static final Map<CFG, Set<Statement>> CACHE = Collections.synchronizedMap(new WeakHashMap<>());

	private LoopHeads() {
	}

	/**
	 * Yields {@code true} if {@code st} is a loop head of its control flow
	 * graph.
	 *
	 * @param st the statement
	 *
	 * @return whether {@code st} is a loop head
	 */
	public static boolean isLoopHead(Statement st) {
		CFG cfg = st.getCFG();
		if (cfg == null || cfg.getIngoingEdges(st).size() < 2)
			return false;
		return CACHE.computeIfAbsent(cfg, LoopHeads::compute).contains(st);
	}

	private static Set<Statement> compute(CFG cfg) {
		Collection<Statement> nodes = cfg.getNodes();
		Collection<Statement> entries = cfg.getEntrypoints();

		// dom(n) = {n} ∪ ⋂ { dom(p) | p predecessor of n }, dom(entry) =
		// {entry}
		Map<Statement, Set<Statement>> dom = new HashMap<>();
		for (Statement n : nodes)
			dom.put(n, entries.contains(n) ? new HashSet<>(Collections.singleton(n)) : new HashSet<>(nodes));
		boolean changed = true;
		while (changed) {
			changed = false;
			for (Statement n : nodes) {
				if (entries.contains(n))
					continue;
				Set<Statement> result = null;
				for (Edge in : cfg.getIngoingEdges(n)) {
					Set<Statement> d = dom.get(in.getSource());
					if (result == null)
						result = new HashSet<>(d);
					else
						result.retainAll(d);
				}
				if (result == null)
					result = new HashSet<>();
				result.add(n);
				if (!result.equals(dom.get(n))) {
					dom.put(n, result);
					changed = true;
				}
			}
		}

		Set<Statement> heads = new HashSet<>();
		for (Statement n : nodes)
			for (Edge in : cfg.getIngoingEdges(n))
				if (dom.get(in.getSource()).contains(n))
					heads.add(n);
		return heads;
	}
}
