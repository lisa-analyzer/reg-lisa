package it.unipr.frontend.reg;

import static it.unipr.frontend.reg.Antlr4Utils.getCol;
import static it.unipr.frontend.reg.Antlr4Utils.getLine;

import it.unipr.cfg.InputExpression;
import it.unipr.cfg.InputIntvExpression;
import it.unipr.cfg.InputNegExpression;
import it.unipr.cfg.InputPosExpression;
import it.unipr.cfg.ReluExpression;
import it.unipr.reg.antlr.RegLexer;
import it.unipr.reg.antlr.RegParser;
import it.unipr.reg.antlr.RegParser.InputContext;
import it.unipr.reg.antlr.RegParser.InputIntvContext;
import it.unipr.reg.antlr.RegParser.InputNegContext;
import it.unipr.reg.antlr.RegParser.InputPosContext;
import it.unipr.reg.antlr.RegParser.ReluContext;
import it.unipr.reg.antlr.RegParser.Unary_minusContext;
import it.unipr.reg.antlr.RegParserBaseVisitor;
import it.unive.lisa.program.ClassUnit;
import it.unive.lisa.program.Program;
import it.unive.lisa.program.SourceCodeLocation;
import it.unive.lisa.program.cfg.CFG;
import it.unive.lisa.program.cfg.CodeMemberDescriptor;
import it.unive.lisa.program.cfg.VariableTableEntry;
import it.unive.lisa.program.cfg.edge.FalseEdge;
import it.unive.lisa.program.cfg.edge.SequentialEdge;
import it.unive.lisa.program.cfg.edge.TrueEdge;
import it.unive.lisa.program.cfg.statement.Assignment;
import it.unive.lisa.program.cfg.statement.Expression;
import it.unive.lisa.program.cfg.statement.NoOp;
import it.unive.lisa.program.cfg.statement.Ret;
import it.unive.lisa.program.cfg.statement.Statement;
import it.unive.lisa.program.cfg.statement.VariableRef;
import it.unive.lisa.program.cfg.statement.comparison.Equal;
import it.unive.lisa.program.cfg.statement.comparison.LessOrEqual;
import it.unive.lisa.program.cfg.statement.comparison.LessThan;
import it.unive.lisa.program.cfg.statement.literal.FalseLiteral;
import it.unive.lisa.program.cfg.statement.literal.Float32Literal;
import it.unive.lisa.program.cfg.statement.literal.Int32Literal;
import it.unive.lisa.program.cfg.statement.literal.TrueLiteral;
import it.unive.lisa.program.cfg.statement.logic.And;
import it.unive.lisa.program.cfg.statement.logic.Not;
import it.unive.lisa.program.cfg.statement.numeric.Addition;
import it.unive.lisa.program.cfg.statement.numeric.Multiplication;
import it.unive.lisa.program.cfg.statement.numeric.Subtraction;
import it.unive.lisa.program.type.Int32Type;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.TokenStreamRewriter;
import org.antlr.v4.runtime.misc.Interval;
import org.antlr.v4.runtime.tree.ParseTree;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Frontend class for translating REG language programs into LiSA's Control Flow
 * Graph (CFG) representation. This class implements the Visitor pattern through
 * ANTLR's RegParserBaseVisitor to traverse the Abstract Syntax Tree (AST).
 * <p>
 * The frontend performs the following tasks:
 * <ul>
 * <li>Parse the REG source code using ANTLR4 lexer and parser</li>
 * <li>Construct a LiSA Program object with corresponding ClassUnit</li>
 * <li>Build a complete Control Flow Graph (CFG) by visiting AST nodes</li>
 * <li>Map REG language constructs to appropriate LiSA CFG structures</li>
 * <li>Register variables and handle expression translation</li>
 * </ul>
 * <p>
 * The CFG construction follows these principles:
 * <ul>
 * <li>Each expression node returns a Pair<Statement, Statement> representing
 * entry and exit points</li>
 * <li>Control structures (conditionals, loops) are translated to appropriate
 * branch structures</li>
 * <li>Expressions are translated to their corresponding LiSA statement
 * types</li>
 * </ul>
 * <p>
 *
 * @see it.unipr.reg.antlr.RegParser
 * @see it.unipr.reg.antlr.RegLexer
 * 
 * @author <a href="mailto:vincenzo.arceri@unipr.it">Vincenzo Arceri</a>
 * @author <a href="mailto:francesco.marastoni_02@studenti.univr.it">Francesco
 *             Marastoni</a>
 * @author <a href="mailto:amos.loverde@studenti.univr.it">Amos Lo Verde</a>
 */
public class RegLiSAFrontend extends RegParserBaseVisitor<Object> {

	/**
	 * The path to the source file being processed.
	 */
	private final String file;

	/**
	 * The LiSA Program object being constructed to represent the Reg program.
	 */
	private final Program program;

	/**
	 * The Control Flow Graph (CFG) being constructed for the current program.
	 */
	private final CFG currentCFG;

	/**
	 * The descriptor containing metadata about the code being processed,
	 * including variable declarations.
	 */
	private final CodeMemberDescriptor descriptor;

	/**
	 * Logger instance for debugging and information output.
	 */
	private static final Logger log = LogManager.getLogger(RegLiSAFrontend.class);

	// region Initialization and Setup

	/**
	 * Constructs a new RegLiSAFrontend instance to process the specified source
	 * file. Initializes the Program, ClassUnit, CodeMemberDescriptor, and CFG
	 * objects needed to represent the Reg program in LiSA.
	 *
	 * @param file The path to the source file to process
	 */
	public RegLiSAFrontend(String file) {
		this.file = file;
		this.program = new Program(new RegLiSAFeatures(), new RegLiSATypeSystem());

		// Create a class unit to represent the program
		ClassUnit unit = new ClassUnit(new SourceCodeLocation(file, 0, 0), program, "program", false);

		// Create a descriptor for the "function" that will contain the
		// program's code
		// Since Reg doesn't have functions, we represent the entire program as
		// a single function
		CodeMemberDescriptor cfgDesc = new CodeMemberDescriptor(new SourceCodeLocation(file, 0, 0), unit, false,
				"function");

		// Initialize the CFG for the program
		this.currentCFG = new CFG(cfgDesc);
		this.descriptor = cfgDesc;

		// Add the CFG to the descriptor and the unit to the program
		unit.addCodeMember(currentCFG);
		program.addUnit(unit);
	}

	/**
	 * Static factory method to process a Reg source file and return the
	 * resulting LiSA Program object.
	 *
	 * @param file The path to the source file to process
	 * 
	 * @return The constructed LiSA Program object
	 * 
	 * @throws IOException If an I/O error occurs while reading the file
	 */
	public static Program processFile(String file) throws IOException {
		return new RegLiSAFrontend(file).work();
	}

	/**
	 * Number of iterates of each Kleene star that are computed separately
	 * before falling back to the standard loop fixpoint. {@code 0} (the
	 * default) keeps the standard while-loop translation.
	 */
	private static int kleeneUnrolling = 0;

	/**
	 * Sets how many iterates of each Kleene star are computed separately.
	 * <p>
	 * With {@code k > 0}, {@code (b ?; S)*} is evaluated as in the regular
	 * commands semantics, {@code ⊔_n (b?; S)^n}, by joining the first {@code k}
	 * iterates, each computed on the abstract output of the previous one, with
	 * the standard loop started after {@code k} iterations (which keeps the
	 * analysis sound when the loop runs longer); the exit condition {@code !b}
	 * is then applied to the join. When the guard fails within {@code k}
	 * iterations, the trailing loop is unreachable and the result is exactly
	 * the join of the iterates.
	 *
	 * @param k the number of iterates computed separately ({@code 0} disables
	 *              it)
	 */
	public static void setKleeneUnrolling(int k) {
		kleeneUnrolling = Math.max(0, k);
	}

	/**
	 * Rewrites every outermost Kleene star {@code (b ?; S)*} of {@code source}
	 * into
	 * {@code ((skip | ((b?); S) | ... | ((b?); S)^k; (b ?; S)*); (!(b) ?))}.
	 * The rewriting is done on a single line, so the positions of the
	 * statements following the loop are left unchanged.
	 */
	static String unrollKleene(String source, String name, int k) {
		CharStream chars = CharStreams.fromString(source, name);
		CommonTokenStream tokens = new CommonTokenStream(new RegLexer(chars));
		RegParser parser = new RegParser(tokens);
		ParseTree tree = parser.program();

		List<RegParser.KleeneContext> loops = new ArrayList<>();
		collectOutermostKleene(tree, loops);
		if (loops.isEmpty())
			return source;

		TokenStreamRewriter rewriter = new TokenStreamRewriter(tokens);
		for (RegParser.KleeneContext loop : loops) {
			String b = text(chars, loop.b());
			String body = chars.getText(Interval.of(loop.e(0).start.getStartIndex(),
					loop.e(loop.e().size() - 1).stop.getStopIndex()));
			String iterate = "((" + b + " ?); " + body + ")";

			List<String> branches = new ArrayList<>();
			branches.add("skip");
			for (int i = 1; i <= k; i++) {
				StringBuilder sb = new StringBuilder("(");
				for (int j = 0; j < i; j++)
					sb.append(j == 0 ? "" : "; ").append(iterate);
				if (i == k)
					sb.append("; (").append(b).append(" ?; ").append(body).append(")*");
				branches.add(sb.append(")").toString());
			}
			String union = branches.get(k);
			for (int i = k - 1; i >= 0; i--)
				union = "(" + branches.get(i) + " | " + union + ")";

			// put the expansion on the first line of the loop, then pad with
			// the
			// loop's line breaks so that later statements keep their lines
			String original = text(chars, loop);
			String expansion = ("(" + union + "; (!(" + b + ") ?))").replaceAll("\\s*\\R\\s*", " ");
			String padding = original.replaceAll("[^\\n]", "");
			rewriter.replace(loop.start, loop.stop, expansion + padding);
		}
		return rewriter.getText();
	}

	private static void collectOutermostKleene(ParseTree node, List<RegParser.KleeneContext> out) {
		if (node instanceof RegParser.KleeneContext) {
			out.add((RegParser.KleeneContext) node);
			return;
		}
		for (int i = 0; i < node.getChildCount(); i++)
			collectOutermostKleene(node.getChild(i), out);
	}

	private static String text(CharStream chars, ParserRuleContext ctx) {
		return chars.getText(Interval.of(ctx.start.getStartIndex(), ctx.stop.getStopIndex()));
	}

	/**
	 * Performs the actual work of parsing the input file and constructing the
	 * LiSA Program object. Sets up the ANTLR lexer and parser, then initiates
	 * the AST traversal by visiting the root program node.
	 *
	 * @return The constructed LiSA Program object
	 * 
	 * @throws IOException If an I/O error occurs while reading the file
	 */
	private Program work() throws IOException {
		try {
			// Set up the ANTLR lexer
			RegLexer lexer;
			if (kleeneUnrolling > 0) {
				String source = new String(Files.readAllBytes(Paths.get(file)), StandardCharsets.UTF_8);
				String unrolled = unrollKleene(source, file, kleeneUnrolling);
				log.info("Kleene stars evaluated iterate-wise up to {} iterations:\n{}", kleeneUnrolling, unrolled);
				lexer = new RegLexer(CharStreams.fromString(unrolled, file));
			} else
				try (InputStream stream = new FileInputStream(file)) {
					lexer = new RegLexer(CharStreams.fromStream(stream, StandardCharsets.UTF_8));
				}

			// Set up the ANTLR parser
			RegParser parser = new RegParser(new CommonTokenStream(lexer));
			log.info("Parsing {}", file);

			// Start the visitor pattern by visiting the root program node
			return visitProgram(parser.program());
		} catch (IOException e) {
			throw new IOException("Unable to open " + file, e);
		}
	}

	// endregion

	// region Program Structure Visitors

	/**
	 * Visits the program context node (root of the AST), processes the main
	 * program expression, and completes the CFG construction by adding a return
	 * statement and simplifying the graph.
	 * <p>
	 * This method serves as the entry point for the visitor pattern traversal.
	 * It:
	 * <ol>
	 * <li>Visits the main expression to build the program's CFG</li>
	 * <li>Adds the first statement as the CFG entry point</li>
	 * <li>Appends a return statement at the end of the CFG</li>
	 * <li>Simplifies the CFG by removing NoOp nodes and redundant edges</li>
	 * </ol>
	 * <p>
	 * Grammar rule: <code>program: expr EOF;</code>
	 * <p>
	 * The CFG structure is created as follows:
	 * <p>
	 * <img src="doc-files/visitProgram.jpg" alt="CFG structure for
	 * visitProgram">
	 *
	 * @param ctx The program context from the parser
	 * 
	 * @return The fully constructed LiSA Program object ready for static
	 *             analysis
	 */
	@Override
	@SuppressWarnings("unchecked")
	public Program visitProgram(RegParser.ProgramContext ctx) {
		// Visit the main expression in the program
		// This will visit all expressions recursively
		Pair<Statement, Statement> exprPair = (Pair<Statement, Statement>) visit(ctx.expr());
		Statement firstEntry = exprPair.getLeft();
		Statement lastExit = exprPair.getRight();

		// Add the entry point to the CFG
		currentCFG.addNode(firstEntry);
		currentCFG.getEntrypoints().add(firstEntry);

		// Add a return statement at the end of the program
		SourceCodeLocation loc = new SourceCodeLocation(file, ctx.getStop().getLine(),
				ctx.getStop().getCharPositionInLine());
		Ret eof = new Ret(currentCFG, loc);
		currentCFG.addNode(eof);
		currentCFG.addEdge(new SequentialEdge(lastExit, eof));

		// Simplify the CFG by eliminating NoOp nodes
		currentCFG.simplify();

		log.info("Nodes: {}", currentCFG.getNodes());
		log.info("Edges: {}", currentCFG.getEdges());
		log.info("Variables: {}", descriptor.getVariables());

		return program;
	}

	/**
	 * Processes a sequence of expressions by visiting each one and creating
	 * sequential edges between them in the CFG.
	 * <p>
	 * The method creates a chain of connected expressions where:
	 * <ul>
	 * <li>Each expression is visited to get its entry and exit points</li>
	 * <li>The exit point of expression <code>i</code> is connected to the entry
	 * point of expression <code>i + 1</code></li>
	 * <li>The returned pair contains the entry of the first expression and exit
	 * of the last expression</li>
	 * </ul>
	 * <p>
	 * CFG structure created:
	 * 
	 * <pre>
	 * firstEntry → ... → firstExit → secondEntry → ... → secondExit → ... → lastEntry → ... → lastExit
	 * </pre>
	 * <p>
	 * Grammar rule: <code>expr: e (SEQ e)*;</code>
	 * <p>
	 * The CFG structure is created as follows:
	 * <p>
	 * <img src="doc-files/visitSeq.jpg" alt="CFG structure for visitSeq">
	 *
	 * @param ctx The sequence context from the parser
	 * 
	 * @return A pair where:
	 *             <ul>
	 *             <li>left: the entry point statement of the first
	 *             expression</li>
	 *             <li>right: the exit point statement of the last
	 *             expression</li>
	 *             </ul>
	 */
	@Override
	@SuppressWarnings("unchecked")
	public Pair<Statement, Statement> visitSeq(RegParser.SeqContext ctx) {
		// Visit the first expression in the sequence
		Pair<Statement, Statement> firstPair = (Pair<Statement, Statement>) visit(ctx.e(0));
		log.info("Pair 0: {}", firstPair);

		Statement firstEntry = firstPair.getLeft();
		Statement last = firstPair.getRight();

		// Visit each later expression and connect it to the previous one
		for (int i = 1; i < ctx.e().size(); i++) {
			Pair<Statement, Statement> pair = (Pair<Statement, Statement>) visit(ctx.e(i));
			log.info("Pair {}: {}", i, pair);

			Statement entry = pair.getLeft();
			Statement exit = pair.getRight();

			// Connect the exit of the previous expression to the entry of the
			// current one
			// latestExit -> CurrentEntry
			currentCFG.addNode(entry);
			currentCFG.addEdge(new SequentialEdge(last, entry));

			// Update the last exit point
			last = exit;
		}

		// Return the entry of the first expression and the exit of the last one
		return Pair.of(firstEntry, last);
	}

	/**
	 * Visits a parenthesized expression and delegates to the enclosed
	 * expression.
	 * <p>
	 * Grammar: <code>e: LPAR expr RPAR</code>
	 *
	 * @param ctx The parenthesized expression context from the parser
	 * 
	 * @return The result of visiting the enclosed expression
	 */
	@Override
	@SuppressWarnings("unchecked")
	public Pair<Statement, Statement> visitE_par(RegParser.E_parContext ctx) {
		log.info("Visiting e_par");
		return (Pair<Statement, Statement>) visit(ctx.expr());
	}

	// endregion

	// region Statement Visitors

	/**
	 * Visits a no-operation expression (noop) and creates a corresponding NoOp
	 * node in the CFG.
	 * <p>
	 * Grammar: <code>e: NOOP</code>
	 * <p>
	 * The CFG structure is created as follows:
	 * <p>
	 * <img src="doc-files/visitNoop.jpg" alt="CFG structure for visitNoop">
	 *
	 * @param ctx The noop context from the parser
	 * 
	 * @return A pair containing the NoOp node as both entry and exit points
	 */
	@Override
	public Pair<Statement, Statement> visitNoop(RegParser.NoopContext ctx) {
		// Create a source code location for the noop
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));

		// Create a NoOp statement
		NoOp noop = new NoOp(currentCFG, loc);
		currentCFG.addNode(noop);
		log.info("Noop at {}", loc);

		// Return the noop as both entry and exit points since it's a single
		// node
		return Pair.of(noop, noop);
	}

	/**
	 * Visits an assignment expression and creates a corresponding Assignment
	 * node in the CFG. If the variable is not declared yet, it adds it to the
	 * descriptor.
	 * <p>
	 * Grammar: <code>e: ID ASSIGN a</code>
	 * <p>
	 * The CFG structure is created as follows:
	 * <p>
	 * <img src="doc-files/visitAssign.jpg" alt="CFG structure for visitAssign">
	 *
	 * @param ctx The assignment context from the parser
	 * 
	 * @return A pair containing the Assignment node as both entry and exit
	 *             points
	 */
	@Override
	public Pair<Statement, Statement> visitAssign(RegParser.AssignContext ctx) {

		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));

		// Create a variable reference for the target (left side of assignment)
		VariableRef target = new VariableRef(currentCFG, loc, ctx.ID().getText());

		// Visit the expression on the right side of the assignment
		Expression exp = (Expression) visit(ctx.a());

		// Create the assignment statement
		Assignment assign = new Assignment(currentCFG, loc, target, exp);
		currentCFG.addNode(assign);

		// If the variable already exists, we just need to assign it
		for (VariableTableEntry entry : descriptor.getVariables())
			if (entry.getName().equals(ctx.ID().getText())) {
				log.info("Assigning to existing variable {}", entry);
				return Pair.of(assign, assign);
			}

		// If it's a new variable, we need to add it to the descriptor
		log.info("Assign new {} at {}", assign, loc);
		descriptor.addVariable(new VariableTableEntry(loc, 0, ctx.ID().getText()));

		return Pair.of(assign, assign);
	}

	/**
	 * Visits a non-deterministic choice expression (e + e) and creates the
	 * corresponding structure in the CFG with branches for each choice.
	 * <p>
	 * Grammar: <code>e: LPAR e NON_DET_CHOICE e RPAR</code>
	 * <p>
	 * The CFG structure is created as follows:
	 * <p>
	 * <img src="doc-files/visitNDC.jpg" alt="CFG structure for visitNDC">
	 *
	 * @param ctx The non-deterministic choice context from the parser
	 * 
	 * @return A pair containing the entry NoOp node and the exit NoOp node
	 */
	@Override
	@SuppressWarnings("unchecked")
	public Pair<Statement, Statement> visitE_ndc(RegParser.E_ndcContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));

		// Create an initial NoOp node to branch from
		NoOp init = new NoOp(currentCFG, loc);
		currentCFG.addNode(init);

		// Visit both branches of the choice
		Pair<Statement, Statement> left = (Pair<Statement, Statement>) visit(ctx.e(0));
		Pair<Statement, Statement> right = (Pair<Statement, Statement>) visit(ctx.e(1));

		// Connect the initial node to both branches
		currentCFG.addEdge(new SequentialEdge(init, left.getLeft()));
		currentCFG.addEdge(new SequentialEdge(init, right.getLeft()));

		// Create a final NoOp node to join the branches
		NoOp end = new NoOp(currentCFG, new SourceCodeLocation(file, getLine(ctx) + 1, getCol(ctx)));
		currentCFG.addNode(end);

		// Connect both branches to the final node
		currentCFG.addEdge(new SequentialEdge(left.getRight(), end));
		currentCFG.addEdge(new SequentialEdge(right.getRight(), end));
		log.info("NDC at {}", loc);

		// Return the initial and final nodes
		return Pair.of(init, end);
	}

	/**
	 * Translates a conditional expression to a branch structure in the CFG.
	 * <p>
	 * This method handles two cases:
	 * <ol>
	 * <li><b>Assertion-like condition</b>: When no 'then' branch is provided,
	 * creates a structure where the true branch leads to a NoOp and the false
	 * branch to a return (error case, so an exit point)</li>
	 * <li><b>Standard conditional</b>: Creates a branch where the true path
	 * executes the 'then' statements, and both paths eventually merge at an end
	 * node</li>
	 * </ol>
	 * <p>
	 * CFG structure for assertion-like condition:
	 * 
	 * <pre>
	 *       cond ─── TrueEdge ───→ NoOp
	 *         │
	 *         └─── FalseEdge ────→ Ret (error case)
	 * </pre>
	 * <p>
	 * CFG structure for standard conditional:
	 * 
	 * <pre>
	 *       cond ─── TrueEdge ───→ thenBlock ───→ end
	 *         │                                    ▲
	 *         └──── FalseEdge ─────────────────────┘
	 * </pre>
	 * <p>
	 * Grammar rule: <code>e: LPAR b COND (SEQ e (SEQ e)*)? RPAR</code>
	 * <p>
	 * Examples:
	 * <ul>
	 * <li><code>(x < 10 ? ) ...</code> - assertion-like condition</li>
	 * <li><code>(x < 10 ? x := x + 1 ; ...)</code> - standard conditional</li>
	 * </ul>
	 * <p>
	 * The CFG structure is created as follows:
	 * <p>
	 * <ul>
	 * <li>For assertion-like conditions:
	 * <p>
	 * <img src="doc-files/visitCond - Assert.jpg" alt="CFG structure for
	 * visitCond (assertion-like)">
	 * <li>For standard conditionals:
	 * <p>
	 * <img src="doc-files/visitCond - Classic.jpg" alt="CFG structure for
	 * visitCond (classic)">
	 * </ul>
	 *
	 * @param ctx The conditional expression context from the parser
	 * 
	 * @return A pair where:
	 *             <ul>
	 *             <li>left: the condition node (entry point)</li>
	 *             <li>right: the NoOp or end node (exit point)</li>
	 *             </ul>
	 * 
	 * @see #visitKleene(RegParser.KleeneContext)
	 * @see #processBlock(List, Expression, SourceCodeLocation, boolean)
	 */
	@Override
	public Pair<Statement, Statement> visitCond(RegParser.CondContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));

		// Visit the condition expression
		Expression cond = (Expression) visit(ctx.b());
		currentCFG.addNode(cond);

		// Handle the case where there's no then branch (assertion-like)
		System.out.println("Expression: " + ctx.e());
		if (ctx.e().isEmpty()) {
			System.out.println("Semo qua");
			NoOp noop = new NoOp(currentCFG, loc);
			currentCFG.addNode(noop);
			currentCFG.addEdge(new TrueEdge(cond, noop));

			// Create a return node for the false branch
			Ret falseAssert = new Ret(currentCFG, new SourceCodeLocation(file, getLine(ctx) + 1, getCol(ctx)));
			currentCFG.addNode(falseAssert);
			currentCFG.addEdge(new FalseEdge(cond, falseAssert));
			log.info("Assert like Cond at {}", loc);
			return Pair.of(cond, noop);
		}

		// Process the conditional block
		return processConditionalBlock(ctx, cond, loc);
	}

	/**
	 * Visits a Kleene star expression (while loop) and creates the
	 * corresponding structure in the CFG with a loop back from the end of the
	 * body to the condition.
	 * <p>
	 * Grammar: <code>e: LPAR b COND SEQ e (SEQ e)* RPAR TIMES</code>
	 * <p>
	 * The CFG structure is created as follows:
	 * <p>
	 * <img src="doc-files/visitKleene.jpg" alt="CFG structure for visitKleene">
	 *
	 * @param ctx The Kleene star expression context from the parser
	 * 
	 * @return A pair containing the condition node as entry and the end node as
	 *             exit
	 */
	@Override
	public Pair<Statement, Statement> visitKleene(RegParser.KleeneContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));

		// Visit the condition expression
		Expression cond = (Expression) visit(ctx.b());
		currentCFG.addNode(cond);

		// Process the loop body
		return processConditionalBlock(ctx, cond, loc);
	}

	// endregion

	// region Arithmetic Expression Visitors

	/**
	 * Visits a numeric literal and creates a corresponding Int32Literal node.
	 * <p>
	 * Grammar: <code>a: NUM</code>
	 *
	 * @param ctx The numeric literal context from the parser
	 * 
	 * @return The Int32Literal expression
	 */
	@Override
	public Expression visitNum(RegParser.NumContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));
		log.info("Num at {}", loc);
		return new Int32Literal(currentCFG, loc, Integer.parseInt(ctx.NUM().getText()));
	}

	/**
	 * Visits a decimal literal and creates a corresponding
	 * {@link Float32Literal} node.
	 * <p>
	 * Grammar: <code>a: DECIMAL</code>
	 *
	 * @param ctx The decimal literal context from the parser
	 *
	 * @return The Float32Literal expression
	 */
	@Override
	public Expression visitDecimal(RegParser.DecimalContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));
		log.info("Decimal at {}", loc);
		return new Float32Literal(currentCFG, loc, Float.parseFloat(ctx.DECIMAL().getText()));
	}

	@Override
	public Object visitUnary_minus(Unary_minusContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));
		Expression left = (Expression) visit(ctx.a());

		log.info("Subtraction at {}", loc);
		Int32Literal zero = new Int32Literal(currentCFG, loc, 0);
		return new Subtraction(currentCFG, loc, zero, left);
	}

	/**
	 * Visit an identifier and create a reference to the corresponding variable.
	 * <p>
	 * Grammar: <code>a: ID</code>
	 *
	 * @param ctx The identifier context from the parser
	 *
	 * @return The VariableRef expression
	 *
	 * @throws IllegalStateException If the variable is not declared
	 */
	@Override
	public Expression visitId(RegParser.IdContext ctx) throws IllegalStateException {
		// If the variable is in the declaration list, we reference it
		for (VariableTableEntry entry : descriptor.getVariables())
			if (entry.getName().equals(ctx.ID().getText())) {
				log.info("Referencing existing variable {}", entry);
				return new VariableRef(currentCFG, new SourceCodeLocation(file, getLine(ctx), getCol(ctx)),
						ctx.getText(), Int32Type.INSTANCE);
			}

		throw new IllegalStateException("Variable " + ctx.ID().getText() + " not declared");
	}

	/**
	 * Visits an addition or subtraction expression and creates the
	 * corresponding Addition or Subtraction node.
	 * <p>
	 * Grammar: <code>a: a op = (PLUS | MINUS) a</code>
	 *
	 * @param ctx The addition or subtraction context from the parser
	 * 
	 * @return The Addition or Subtraction expression
	 */
	@Override
	public Expression visitPlus_minus(RegParser.Plus_minusContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));
		Expression left = (Expression) visit(ctx.a(0));
		Expression right = (Expression) visit(ctx.a(1));

		// Determine the operator type and create the appropriate expression

		log.info("Addition at {}", loc);
		return new Addition(currentCFG, loc, left, right);
	}

	@Override
	public Object visitInput(InputContext ctx) {
		return new InputExpression(currentCFG, new SourceCodeLocation(file, getLine(ctx), getCol(ctx)));
	}

	@Override
	public Object visitInputPos(InputPosContext ctx) {
		return new InputPosExpression(currentCFG, new SourceCodeLocation(file, getLine(ctx), getCol(ctx)));
	}

	@Override
	public Object visitInputNeg(InputNegContext ctx) {
		return new InputNegExpression(currentCFG, new SourceCodeLocation(file, getLine(ctx), getCol(ctx)));
	}

	@Override
	public Object visitInputIntv(InputIntvContext ctx) {
		return new InputIntvExpression(currentCFG, new SourceCodeLocation(file, getLine(ctx), getCol(ctx)));
	}

	@Override
	public Object visitRelu(ReluContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));
		Expression arg = (Expression) visit(ctx.a());
		ReluExpression relu = new ReluExpression(currentCFG, loc, arg);
		return Pair.of(relu, relu);
	}

	/**
	 * Visits a multiplication expression and creates a corresponding
	 * Multiplication node. There's a particular visitor for this operation to
	 * handle precedence correctly.
	 * <p>
	 * Grammar: <code>a: a TIMES a</code>
	 *
	 * @param ctx The multiplication context from the parser
	 * 
	 * @return The Multiplication expression
	 */
	@Override
	public Expression visitTimes(RegParser.TimesContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));
		Expression left = (Expression) visit(ctx.a(0));
		Expression right = (Expression) visit(ctx.a(1));
		log.info("Multiplication at {}", loc);
		return new Multiplication(currentCFG, loc, left, right);
	}

	/**
	 * Visits a parenthesized arithmetic expression and delegates to the
	 * enclosed expression.
	 * <p>
	 * Grammar: <code>a: LPAR a RPAR</code>
	 *
	 * @param ctx The parenthesized arithmetic expression context from the
	 *                parser
	 * 
	 * @return The result of visiting the enclosed expression
	 */
	@Override
	public Expression visitA_par(RegParser.A_parContext ctx) {
		log.info("Visiting a_par");
		return (Expression) visit(ctx.a());
	}

	// endregion

	// region Boolean Expression Visitors

	/**
	 * Visits a parenthesized boolean expression and delegates to the enclosed
	 * expression.
	 * <p>
	 * Grammar: <code>b: LPAR b RPAR</code>
	 *
	 * @param ctx The parenthesized boolean expression context from the parser
	 * 
	 * @return The result of visiting the enclosed expression
	 */
	@Override
	public Expression visitB_par(RegParser.B_parContext ctx) {
		log.info("Visiting b_par");
		return (Expression) visit(ctx.b());
	}

	/**
	 * Visits a comparison expression (equal, less or equal, less than) and
	 * creates the corresponding comparison node.
	 * <p>
	 * Grammar: <code>b: a op = (EQ | LEQ | LE) a</code>
	 *
	 * @param ctx The comparison expression context from the parser
	 * 
	 * @return The comparison expression (Equal, LessOrEqual, or LessThan)
	 */
	@Override
	public Expression visitEq_leq_le(RegParser.Eq_leq_leContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));
		Expression left = (Expression) visit(ctx.a(0));
		Expression right = (Expression) visit(ctx.a(1));

		// Determine the operator type and create the appropriate expression
		switch (ctx.op.getText()) {
		case "=":
			log.info("Equal at {}", loc);
			return new Equal(currentCFG, loc, left, right);
		case "<=":
			log.info("LessOrEqual at {}", loc);
			return new LessOrEqual(currentCFG, loc, left, right);
		case "<":
			log.info("LessThan at {}", loc);
			return new LessThan(currentCFG, loc, left, right);
		default:
			throw new UnsupportedOperationException("Unsupported operator " + ctx.op.getText());
		}
	}

	/**
	 * Visits a true literal and creates a corresponding TrueLiteral node.
	 * <p>
	 * Grammar: <code>b: TRUE</code>
	 *
	 * @param ctx The true literal context from the parser
	 * 
	 * @return The TrueLiteral expression
	 */
	@Override
	public Expression visitTrue(RegParser.TrueContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));
		log.info("True at {}", loc);
		return new TrueLiteral(currentCFG, loc);
	}

	/**
	 * Visits a false literal and creates a corresponding FalseLiteral node.
	 * <p>
	 * Grammar: * <code>b: FALSE</code>
	 *
	 * @param ctx The false literal context from the parser
	 * 
	 * @return The FalseLiteral expression
	 */
	@Override
	public Expression visitFalse(RegParser.FalseContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));
		log.info("False at {}", loc);
		return new FalseLiteral(currentCFG, loc);
	}

	/**
	 * Visits a logical AND expression and creates a corresponding And node.
	 * <p>
	 * Grammar: <code>b: b AND b</code>
	 *
	 * @param ctx The logical AND expression context from the parser
	 * 
	 * @return The And expression
	 */
	@Override
	public Expression visitAnd(RegParser.AndContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));
		Expression left = (Expression) visit(ctx.b(0));
		Expression right = (Expression) visit(ctx.b(1));
		log.info("And at {}", loc);
		return new And(currentCFG, loc, left, right);
	}

	/**
	 * Visits a logical NOT expression and creates a corresponding Not node.
	 * <p>
	 * Grammar: <code>b: NOT b</code>
	 *
	 * @param ctx The logical NOT expression context from the parser
	 * 
	 * @return The Not expression
	 */
	@Override
	public Expression visitNot(RegParser.NotContext ctx) {
		SourceCodeLocation loc = new SourceCodeLocation(file, getLine(ctx), getCol(ctx));
		Expression exp = (Expression) visit(ctx.b());
		log.info("Not at {}", loc);
		return new Not(currentCFG, loc, exp);
	}

	// endregion

	// region Helper Methods

	/**
	 * Helper method to process a conditional block from a Cond context.
	 * Delegates to the generic processBlock method.
	 *
	 * @param ctx  The conditional expression context
	 * @param cond The condition expression node
	 * @param loc  The source code location
	 * 
	 * @return A pair containing the condition node as entry and the end node as
	 *             exit
	 */
	private Pair<Statement, Statement> processConditionalBlock(RegParser.CondContext ctx, Expression cond,
			SourceCodeLocation loc) {
		return processBlock(ctx.e(), cond, loc, false);
	}

	/**
	 * Helper method to process a conditional block from a Kleene context.
	 * Delegates to the generic processBlock method.
	 *
	 * @param ctx  The Kleene star expression context
	 * @param cond The condition expression node
	 * @param loc  The source code location
	 * 
	 * @return A pair containing the condition node as entry and the end node as
	 *             exit
	 */
	private Pair<Statement, Statement> processConditionalBlock(RegParser.KleeneContext ctx, Expression cond,
			SourceCodeLocation loc) {
		return processBlock(ctx.e(), cond, loc, true);
	}

	/**
	 * Creates the CFG structure for a conditional block or loop body based on a
	 * list of expressions.
	 * <p>
	 * This helper method is used by both conditional (if-then) and Kleene star
	 * (loop) constructs to:
	 * <ol>
	 * <li>Visit each expression in the block and connect them sequentially</li>
	 * <li>Connect the condition to the first statement with a TrueEdge</li>
	 * <li>Connect the last statement appropriately based on a construct
	 * type:</li>
	 * <ul>
	 * <li>For conditionals: connect to the end NoOp node</li>
	 * <li>For loops (Kleene): connect back to the condition node</li>
	 * </ul>
	 * <li>Connect the condition's false branch to the end node</li>
	 * </ol>
	 * <p>
	 * CFG structure for conditional (isKleene = false):
	 * 
	 * <pre>
	 *         ┌─── TrueEdge ───→ block ───→ end
	 *         │                              ▲
	 *       cond                             │
	 *         │                              │
	 *         └─── FalseEdge ────────────────┘
	 * </pre>
	 * <p>
	 * CFG structure for loop (isKleene = true):
	 * 
	 * <pre>
	 *         ┌─── TrueEdge ───→ block ──┐
	 *         │                          │
	 *       cond ←───────────────────────┘
	 *         │
	 *         └─── FalseEdge ───→ end
	 * </pre>
	 *
	 * @param expressions The list of expressions in the block
	 * @param cond        The condition expression node
	 * @param loc         The source code location for new nodes
	 * @param isKleene    True if this is a Kleene star (loop), false if it's a
	 *                        conditional
	 * 
	 * @return A pair where:
	 *             <ul>
	 *             <li>left: the condition node (entry point of the
	 *             structure)</li>
	 *             <li>right: the end node (exit point of the structure)</li>
	 *             </ul>
	 */
	@SuppressWarnings("unchecked")
	private Pair<Statement, Statement> processBlock(List<? extends RegParser.EContext> expressions, Expression cond,
			SourceCodeLocation loc, boolean isKleene) {
		// Visit the first expression in the block
		Pair<Statement, Statement> firstPair = (Pair<Statement, Statement>) visit(expressions.get(0));
		currentCFG.addEdge(new TrueEdge(cond, firstPair.getLeft()));

		Pair<Statement, Statement> lastPair = firstPair;

		// Visit and connect each expression in the block sequentially
		for (int i = 1; i < expressions.size(); i++) {
			Pair<Statement, Statement> pair = (Pair<Statement, Statement>) visit(expressions.get(i));
			currentCFG.addNode(pair.getLeft());
			currentCFG.addEdge(new SequentialEdge(lastPair.getRight(), pair.getLeft()));
			lastPair = pair;
		}

		// Create an end node for the block
		NoOp end = new NoOp(currentCFG, loc);
		currentCFG.addNode(end);

		// Connect the last statement to either the condition (for loops) or the
		// end node
		if (isKleene) {
			log.info("Kleene at {}", loc);
			// For Kleene star (loops), connect back to the condition
			currentCFG.addEdge(new SequentialEdge(lastPair.getRight(), cond));
		} else {
			log.info("Cond at {}", loc);
			// For conditionals, connect to the end node
			currentCFG.addEdge(new SequentialEdge(lastPair.getRight(), end));
		}

		// Connect the false branch of the condition to the end node to create
		// an exit point
		currentCFG.addEdge(new FalseEdge(cond, end));

		return Pair.of(cond, end);
	}

	// endregion
}