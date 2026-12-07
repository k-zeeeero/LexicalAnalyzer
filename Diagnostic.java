/**
 * A message from the analyzer, with the line it refers to:
 *   - LEXICAL: an INVALID token from the lexer, which the parser skipped
 *   - ERROR:   a syntax error
 *   - WARNING: something allowed by the grammar but probably wrong (for example, an integer too large for int)
 */
public class Diagnostic {

    public enum Kind { LEXICAL, ERROR, WARNING }

    private final Kind kind;
    private final int line;
    private final String message;

    public Diagnostic(Kind kind, int line, String message) {
        this.kind = kind;
        this.line = line;
        this.message = message;
    }

    public Kind getKind() {
        return kind;
    }

    public int getLine() {
        return line;
    }

    public String getMessage() {
        return message;
    }

    @Override
    public String toString() {
        return "Line " + line + ": " + message;
    }
}
