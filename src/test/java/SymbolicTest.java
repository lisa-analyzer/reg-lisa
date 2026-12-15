import it.unipr.analysis.CombinationDomain;
import it.unive.lisa.AnalysisSetupException;
import it.unive.lisa.analysis.SimpleAbstractDomain;
import it.unive.lisa.analysis.heap.MonolithicHeap;
import it.unive.lisa.analysis.types.InferredTypes;
import it.unive.lisa.interprocedural.ModularWorstCaseAnalysis;
import it.unive.lisa.interprocedural.callgraph.RTACallGraph;
import it.unive.lisa.outputs.JSONReportDumper;
import it.unive.lisa.outputs.JSONResults;
import java.io.IOException;
import org.junit.Test;

public class SymbolicTest extends RegLiSAAnalysisExecutor {

	private static CronConfiguration conf(String subDir, CombinationDomain<?> domain) {
		CronConfiguration conf = new CronConfiguration();
		conf.testDir = "symbolic/" + subDir;
		conf.programFile = "example.reg";
		conf.analysis = new SimpleAbstractDomain<>(new MonolithicHeap(), domain, new InferredTypes());
		conf.outputs.add(new JSONReportDumper());
		conf.outputs.add(new JSONResults<>());
		conf.useWideningPoints = false;
		conf.wideningThreshold = 0;
		conf.compareWithOptimization = false;
		conf.callGraph = new RTACallGraph();
		conf.interproceduralAnalysis = new ModularWorstCaseAnalysis<>();
		return conf;
	}

	@Test
	public void testSimpleNN() throws AnalysisSetupException, IOException {
		perform(conf("simpleNN", CombinationDomain.forInterval()));
	}

	@Test
	public void testSymbolic1() throws AnalysisSetupException, IOException {
		perform(conf("test1", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic2() throws AnalysisSetupException, IOException {
		perform(conf("test2", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic3() throws AnalysisSetupException, IOException {
		perform(conf("test3", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic4() throws AnalysisSetupException, IOException {
		perform(conf("test4", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic5() throws AnalysisSetupException, IOException {
		perform(conf("test5", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic6() throws AnalysisSetupException, IOException {
		perform(conf("test6", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic7() throws AnalysisSetupException, IOException {
		perform(conf("test7", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic8() throws AnalysisSetupException, IOException {
		perform(conf("test8", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic9() throws AnalysisSetupException, IOException {
		perform(conf("test9", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic10() throws AnalysisSetupException, IOException {
		perform(conf("test10", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic11() throws AnalysisSetupException, IOException {
		perform(conf("test11", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic12() throws AnalysisSetupException, IOException {
		perform(conf("test12", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic13() throws AnalysisSetupException, IOException {
		perform(conf("test13", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic14() throws AnalysisSetupException, IOException {
		perform(conf("test14", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic15() throws AnalysisSetupException, IOException {
		perform(conf("test15", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic16() throws AnalysisSetupException, IOException {
		perform(conf("test16", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic17() throws AnalysisSetupException, IOException {
		perform(conf("test17", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic18() throws AnalysisSetupException, IOException {
		perform(conf("test18", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic19() throws AnalysisSetupException, IOException {
		perform(conf("test19", CombinationDomain.forSign()));
	}

	@Test
	public void testSymbolic20() throws AnalysisSetupException, IOException {
		perform(conf("test20", CombinationDomain.forInterval()));
	}

	@Test
	public void testSymbolic21() throws AnalysisSetupException, IOException {
		perform(conf("test21", CombinationDomain.forSign()));
	}

	@Test
	public void testRelu() throws AnalysisSetupException, IOException {
		perform(conf("relu", CombinationDomain.forInterval()));
	}

	@Test
	public void testNN() throws AnalysisSetupException, IOException {
		perform(conf("NN", CombinationDomain.forInterval()));
	}

	@Test
	public void testSigns() throws AnalysisSetupException, IOException {
		perform(conf("signs", CombinationDomain.forReducedSign()));
	}

	@Test
	public void testSwap() throws AnalysisSetupException, IOException {
		perform(conf("swap", CombinationDomain.forInterval()));
	}
}
