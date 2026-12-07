import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Entry point of the CLAY analyzer: the lexer followed by the parser.
 *
 * Usage:   java Clay <file.cly>
 *
 *   1. Lexical analysis: prints the symbol table and saves it to symbol_table.txt (Section 12).
 *   2. Syntax analysis:  prints the parse tree with any errors and warnings, and saves it to
 *                        parse_tree.txt (Section 13).
 *
 * INVALID tokens from the lexer are listed and skipped, and parsing goes on without them.
 * (java ClayLexer <file.cly> still runs the lexer on its own.)
 */
public class Clay {

    private static final String SYMBOL_TABLE_FILE = "symbol_table.txt";
    private static final String PARSE_TREE_FILE = "parse_tree.txt";

    public static void main(String[] args) {
        PrintStream out = new PrintStream(System.out, true);
        try {
            out = new PrintStream(System.out, true, "UTF-8");
        } catch (IOException ignored) {
            // keep the default console encoding
        }

        if (args.length != 1) {
            out.println("Usage: java Clay <file.cly>");
            System.exit(1);
        }

        String path = args[0];
        File file = new File(path);
        String fileName = file.getName();

        // Only .cly files can be read (checked before reading).
        if (!fileName.toLowerCase().endsWith(".cly")) {
            out.println("Error: '" + path + "' is not a CLAY source file. Only .cly files can be read.");
            System.exit(1);
        }
        if (!file.isFile()) {
            out.println("Error: file '" + path + "' not found.");
            System.exit(1);
        }

        String source;
        try {
            source = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            out.println("Error: file '" + path + "' could not be read.");
            System.exit(1);
            return;
        }

        // 1. Lexical analysis
        List<Token> tokens = new Lexer(source).tokenize();
        String table = ClayLexer.buildSymbolTable(tokens, fileName);
        out.print(table);
        save(out, SYMBOL_TABLE_FILE, table);
        out.println("Symbol table saved to " + SYMBOL_TABLE_FILE);
        out.println();

        // 2. Syntax analysis
        Parser parser = new Parser(tokens);
        Node tree = parser.parseProgram();
        String report = buildParseReport(tree, parser.getDiagnostics(), fileName);
        out.print(report);
        save(out, PARSE_TREE_FILE, report);
        out.println();
        out.println("Parse tree saved to " + PARSE_TREE_FILE);
    }

    /** The parse tree, then the skipped INVALID tokens, the syntax errors, the warnings and the result. */
    static String buildParseReport(Node tree, List<Diagnostic> diagnostics, String fileName) {
        String nl = System.lineSeparator();
        StringBuilder sb = new StringBuilder();
        sb.append("CLAY SYNTAX ANALYZER - PARSE TREE").append(nl);
        sb.append("Source file: ").append(fileName).append(nl);
        sb.append(nl);
        tree.draw(sb, nl);
        sb.append(nl);

        List<Diagnostic> lexical = ofKind(diagnostics, Diagnostic.Kind.LEXICAL);
        List<Diagnostic> errors = ofKind(diagnostics, Diagnostic.Kind.ERROR);
        List<Diagnostic> warnings = ofKind(diagnostics, Diagnostic.Kind.WARNING);

        appendSection(sb, nl, "Lexical errors (INVALID tokens, skipped by the parser)", lexical);
        appendSection(sb, nl, "Syntax errors", errors);
        appendSection(sb, nl, "Warnings", warnings);

        sb.append(nl);
        if (errors.isEmpty() && lexical.isEmpty()) {
            sb.append("Result: no errors. The program is syntactically correct.").append(nl);
        } else if (errors.isEmpty()) {
            sb.append("Result: no syntax errors once the INVALID tokens are skipped, but the program has ")
              .append(lexical.size()).append(" lexical error(s).").append(nl);
        } else {
            sb.append("Result: ").append(errors.size()).append(" syntax error(s) and ")
              .append(lexical.size()).append(" lexical error(s) found.").append(nl);
        }
        return sb.toString();
    }

    private static void appendSection(StringBuilder sb, String nl, String title, List<Diagnostic> list) {
        sb.append(title).append(": ").append(list.size()).append(nl);
        for (Diagnostic d : list) {
            sb.append("  ").append(d).append(nl);
        }
    }

    /** The diagnostics of one kind, in line order (stable, so same-line messages keep their order). */
    private static List<Diagnostic> ofKind(List<Diagnostic> all, Diagnostic.Kind kind) {
        List<Diagnostic> result = new ArrayList<Diagnostic>();
        for (Diagnostic d : all) {
            if (d.getKind() == kind) {
                result.add(d);
            }
        }
        // insertion sort by line: stable and simple
        for (int i = 1; i < result.size(); i++) {
            Diagnostic d = result.get(i);
            int j = i - 1;
            while (j >= 0 && result.get(j).getLine() > d.getLine()) {
                result.set(j + 1, result.get(j));
                j--;
            }
            result.set(j + 1, d);
        }
        return result;
    }

    private static void save(PrintStream out, String fileName, String text) {
        Writer writer = null;
        try {
            writer = new OutputStreamWriter(Files.newOutputStream(new File(fileName).toPath()), StandardCharsets.UTF_8);
            writer.write(text);
        } catch (IOException e) {
            out.println("Error: could not write " + fileName + ".");
            System.exit(1);
        } finally {
            if (writer != null) {
                try {
                    writer.close();
                } catch (IOException ignored) {
                    // nothing else to do
                }
            }
        }
    }
}
