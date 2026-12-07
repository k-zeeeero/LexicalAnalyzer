import java.util.ArrayList;
import java.util.List;

/**
 * One node of the parse tree.
 *
 * A node is either
 *   - a grammar rule (non-terminal), such as <IfStmt>, which has children, or
 *   - a token (terminal), such as  RES_WORD: if , which has no children.
 */
public class Node {
    private final String label;     // rule name, e.g. "IfStmt"; null for a token node
    private final Token token;      // the token, for a token node; null for a rule node
    private final List<Node> children = new ArrayList<Node>();

    /** Creates a rule node, such as new Node("IfStmt"). */
    public Node(String label) {
        this.label = label;
        this.token = null;
    }

    /** Creates a token node (a leaf of the tree). */
    public Node(Token token) {
        this.label = null;
        this.token = token;
    }

    public Node add(Node child) {
        if (child != null) {
            children.add(child);
        }
        return this;
    }

    public boolean isToken() {
        return token != null;
    }

    public Token getToken() {
        return token;
    }

    public String getLabel() {
        return label;
    }

    public List<Node> getChildren() {
        return children;
    }

    /** How the node is shown in the tree: <IfStmt> for a rule, RES_WORD: if for a token. */
    public String text() {
        if (token != null) {
            return token.getType().name() + ": " + ClayLexer.displayLexeme(token.getLexeme());
        }
        return "<" + label + ">";
    }

    /** Draws this node and everything below it, using plain ASCII lines. */
    public void draw(StringBuilder out, String nl) {
        out.append(text()).append(nl);
        drawChildren(out, "", nl);
    }

    private void drawChildren(StringBuilder out, String prefix, String nl) {
        for (int i = 0; i < children.size(); i++) {
            boolean last = (i == children.size() - 1);
            Node child = children.get(i);
            out.append(prefix).append(last ? "`-- " : "|-- ").append(child.text()).append(nl);
            child.drawChildren(out, prefix + (last ? "    " : "|   "), nl);
        }
    }
}
