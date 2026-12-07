import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The CLAY syntax analyzer (parser).
 *
 * It is a recursive descent parser: every rule of the CLAY grammar (Section 13 of the paper) is one
 * method below, with the same name. Each method reads the tokens of its rule and returns a parse tree
 * node for it.
 *
 * Input:  the token list from the lexer. COMMENT tokens are left out, and INVALID tokens are reported
 *         as lexical errors and skipped, so parsing goes on without them.
 * Output: the parse tree (parseProgram) and a list of errors and warnings (getDiagnostics).
 *
 * Error recovery (panic mode): when a statement has a syntax error, the error is recorded and the
 * parser skips ahead to the end of that statement (the next ';' or '}', or the start of a new
 * statement), then continues. This way every syntax error in a program is reported in one run.
 */
public class Parser {

    // ---------------------------------------------------------------- fixed word lists

    /** Reserved words that name a data type (a blueprint name, an ID, is also a type). */
    private static final Set<String> TYPE_WORDS = new HashSet<String>(Arrays.asList(
            "int", "float", "string", "bool", "char", "object"));

    /** Reserved words that start a statement: the parser re-synchronizes on them after an error. */
    private static final Set<String> STATEMENT_WORDS = new HashSet<String>(Arrays.asList(
            "if", "for", "while", "return", "break", "continue", "print", "mold", "blueprint", "void",
            "int", "float", "string", "bool", "char", "object"));

    private static final BigInteger INT_MAX = BigInteger.valueOf(2147483647L);
    private static final BigInteger INT_MIN_MAGNITUDE = BigInteger.valueOf(2147483648L);

    // ---------------------------------------------------------------- state

    private final List<Token> tokens = new ArrayList<Token>();
    private final List<Diagnostic> diagnostics = new ArrayList<Diagnostic>();
    private final int lastLine;
    private int pos = 0;
    private int blockDepth = 0;          // > 0 while inside { } of an if, loop or function
    private final Set<Token> negatedInts = new HashSet<Token>();   // INT_LITs written right after a unary -

    // Facts about the last postfix expression parsed, used to check assignment targets and statements.
    private boolean lastStartsWithId;
    private boolean lastHasCall;
    private boolean lastHasIncDec;
    private boolean lastEndsWithCallOrIncDec;

    /** Thrown when a rule cannot continue; caught at the statement level for error recovery. */
    private static class ParseError extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient Diagnostic diagnostic;
        final int errorPos;                 // index of the token where the error was found

        ParseError(Diagnostic diagnostic, int errorPos) {
            super(diagnostic.getMessage(), null, false, false);
            this.diagnostic = diagnostic;
            this.errorPos = errorPos;
        }
    }

    // ---------------------------------------------------------------- setup

    public Parser(List<Token> lexerTokens) {
        for (Token t : lexerTokens) {
            if (t.getType() == TokenType.COMMENT) {
                continue;                                   // comments are not part of the grammar
            }
            if (t.getType() == TokenType.INVALID) {         // reported, then skipped
                diagnostics.add(new Diagnostic(Diagnostic.Kind.LEXICAL, t.getLine(),
                        "INVALID token skipped: " + ClayLexer.displayLexeme(t.getLexeme())));
                continue;
            }
            tokens.add(t);
        }
        lastLine = lexerTokens.isEmpty() ? 1 : lexerTokens.get(lexerTokens.size() - 1).getLine();
    }

    public List<Diagnostic> getDiagnostics() {
        return diagnostics;
    }

    // ---------------------------------------------------------------- Program and Statement

    /** Program -> { Statement } EOF */
    public Node parseProgram() {
        Node program = new Node("Program");
        while (!atEnd()) {
            if (check(TokenType.RBRACE_DEL)) {              // a '}' with no matching '{'
                report(Diagnostic.Kind.ERROR, peek().getLine(), "'}' has no matching '{'");
                program.add(new Node("Error").add(leaf(advance())));
                continue;
            }
            program.add(statement());
        }
        return program;
    }

    /** Parses one statement; on a syntax error, records it and skips to the end of the statement. */
    private Node statement() {
        int start = pos;
        try {
            return statementBody();
        } catch (ParseError e) {
            return recover(e, start);
        }
    }

    /**
     * Records the error, skips the rest of the broken statement, and returns an <Error> node with the
     * skipped tokens. If the broken statement has a block (for example an if with a bad condition),
     * the block is still parsed, so the statements inside it are checked and its '}' is not reported
     * as unmatched.
     */
    private Node recover(ParseError e, int start) {
        diagnostics.add(e.diagnostic);
        synchronize(start, e.errorPos);
        Node error = new Node("Error");
        for (int i = start; i < pos; i++) {
            error.add(leaf(tokens.get(i)));
        }
        if (check(TokenType.LBRACE_DEL)) {
            int blockStart = pos;
            try {
                error.add(block());
            } catch (ParseError inner) {                    // the block is not closed before the end of the file
                diagnostics.add(inner.diagnostic);
                for (int i = blockStart; i < pos; i++) {
                    error.add(leaf(tokens.get(i)));         // keep what was read, so no token goes missing
                }
            }
        }
        if (pos == start && !atEnd() && !check(TokenType.RBRACE_DEL)) {
            error.add(leaf(advance()));                     // always make progress
        }
        return error;
    }

    /**
     * Panic mode: skip tokens until the broken statement ends. It ends after a ';' (in a for loop, only
     * once its header's '(' is closed, because the header itself contains ';'), or before a '{' (its
     * block), a '}' that closes an enclosing block, or a word that starts a new statement. A statement
     * word on the same line as the error is skipped, because it is usually the misused word itself
     * (for example  int if = 5; ).
     */
    private void synchronize(int start, int errorPos) {
        int parens = 0;
        int braces = 0;
        for (int i = start; i < pos; i++) {
            TokenType t = tokens.get(i).getType();
            if (t == TokenType.LPAREN_DEL) parens++;
            if (t == TokenType.RPAREN_DEL) parens--;
            if (t == TokenType.LBRACE_DEL) braces++;
            if (t == TokenType.RBRACE_DEL) braces--;
        }
        boolean isFor = start < tokens.size() && isWord(tokens.get(start), "for");
        while (!atEnd()) {
            boolean inForHeader = isFor && parens > 0;
            if (pos > start && tokens.get(pos - 1).getType() == TokenType.EOS_DEL && !inForHeader) {
                return;
            }
            Token t = peek();
            if (t.getType() == TokenType.RBRACE_DEL) {
                if (braces > 0) {                           // closes a '{' this statement opened
                    braces--;
                    advance();
                    continue;
                }
                return;                                     // closes an enclosing block
            }
            if (t.getType() == TokenType.LBRACE_DEL && braces <= 0) {
                return;                                     // the statement's block: recover() parses it
            }
            if (t.getType() == TokenType.RES_WORD && STATEMENT_WORDS.contains(t.getLexeme()) && pos > start
                    && !inForHeader) {
                boolean sameLineAsError = pos == errorPos && pos > 0 && tokens.get(pos - 1).getLine() == t.getLine();
                if (!sameLineAsError) {
                    return;
                }
            }
            if (t.getType() == TokenType.LPAREN_DEL) parens++;
            if (t.getType() == TokenType.RPAREN_DEL) parens--;
            if (t.getType() == TokenType.LBRACE_DEL) braces++;
            advance();
        }
    }

    /** Statement -> Declaration ";" | FunctionDecl | MoldDecl | BlueprintDecl ";" | Assignment ";"
     *             | CallOrIncDec ";" | PrintStmt ";" | IfStmt | ForStmt | WhileStmt
     *             | "break" ";" | "continue" ";" | "return" [ Expr ] ";" */
    private Node statementBody() {
        Token t = peek();
        switch (t.getType()) {
            case RES_WORD:
                String w = t.getLexeme();
                if (w.equals("if")) return ifStmt();
                if (w.equals("for")) return forStmt();
                if (w.equals("while")) return whileStmt();
                if (w.equals("print")) return printStmt();
                if (w.equals("mold")) return moldDecl();
                if (w.equals("blueprint")) return blueprintDecl();
                if (w.equals("break") || w.equals("continue")) return jumpStmt();
                if (w.equals("return")) return returnStmt();
                if (w.equals("void")) return functionDecl();
                if (TYPE_WORDS.contains(w)) return declarationOrFunction();
                if (w.equals("else")) throw errorMessage("'else' has no matching 'if'");
                throw error("a statement");
            case ID:
                if (peekType(1) == TokenType.ID) return declarationOrFunction();   // e.g.  Enemy boss = ...
                return assignmentOrCallStmt();
            case INC_OP:
            case DEC_OP:
                return assignmentOrCallStmt();
            case NOISE_WORD:
                throw errorMessage("noise word '" + t.getLexeme() + "' cannot start a statement");
            default:
                throw error("a statement");
        }
    }

    // ---------------------------------------------------------------- declarations

    /** Chooses between FunctionDecl (Type ID "(") and Declaration ";". */
    private Node declarationOrFunction() {
        if (peekType(1) == TokenType.ID && peekType(2) == TokenType.LPAREN_DEL) {
            return functionDecl();
        }
        Node decl = declaration();
        decl.add(expectSemicolon("after the declaration"));
        return decl;
    }

    /** Declaration -> Type VarDecl { "," VarDecl } */
    private Node declaration() {
        Node decl = new Node("Declaration");
        decl.add(type());
        decl.add(varDecl());
        while (check(TokenType.COMMA_DEL)) {
            decl.add(leaf(advance()));
            decl.add(varDecl());
        }
        return decl;
    }

    /** Type -> "int" | "float" | "string" | "bool" | "char" | "object" | ID */
    private Node type() {
        Token t = peek();
        if (t != null && t.getType() == TokenType.RES_WORD && TYPE_WORDS.contains(t.getLexeme())) {
            return new Node("Type").add(leaf(advance()));
        }
        if (t != null && t.getType() == TokenType.ID) {
            return new Node("Type").add(leaf(advance()));
        }
        if (t != null && t.getType() == TokenType.RES_WORD && t.getLexeme().equals("void")) {
            throw errorMessage("'void' can only be the return type of a function");
        }
        throw error("a data type");
    }

    /** VarDecl -> ID [ "[" [ Expr ] "]" ] [ "=" Initializer ] */
    private Node varDecl() {
        Node v = new Node("VarDecl");
        v.add(leaf(expect(TokenType.ID, "a variable name")));
        if (check(TokenType.LBRACKET_DEL)) {
            v.add(leaf(advance()));
            if (!check(TokenType.RBRACKET_DEL)) {
                v.add(expr());
            }
            v.add(leaf(expect(TokenType.RBRACKET_DEL, "']' to close the array size")));
        }
        if (check(TokenType.ASSIGN_OP)) {
            v.add(leaf(advance()));
            v.add(initializer());
        }
        return v;
    }

    /** Initializer -> Expr | "{" Expr { "," Expr } "}" */
    private Node initializer() {
        if (!check(TokenType.LBRACE_DEL)) {
            return expr();
        }
        Node values = new Node("ArrayValues");
        values.add(leaf(advance()));
        values.add(expr());
        while (check(TokenType.COMMA_DEL)) {
            values.add(leaf(advance()));
            values.add(expr());
        }
        values.add(leaf(expect(TokenType.RBRACE_DEL, "'}' to close the array values")));
        return values;
    }

    /** FunctionDecl -> ( Type | "void" ) ID "(" [ Param { "," Param } ] ")" Block */
    private Node functionDecl() {
        Node f = new Node("FunctionDecl");
        Token first = peek();
        if (blockDepth > 0) {
            report(Diagnostic.Kind.ERROR, first.getLine(),
                    "a function can only be declared at the top level or inside a mold");
        }
        if (checkWord("void")) {
            f.add(leaf(advance()));
        } else {
            f.add(type());
        }
        f.add(leaf(expect(TokenType.ID, "a function name")));
        f.add(leaf(expect(TokenType.LPAREN_DEL, "'(' after the function name")));
        if (!check(TokenType.RPAREN_DEL)) {
            Node params = new Node("Params");
            params.add(param());
            while (check(TokenType.COMMA_DEL)) {
                params.add(leaf(advance()));
                params.add(param());
            }
            f.add(params);
        }
        f.add(leaf(expect(TokenType.RPAREN_DEL, "')' to close the parameter list")));
        f.add(block());
        return f;
    }

    /** Param -> Type ID [ "[" "]" ] */
    private Node param() {
        Node p = new Node("Param");
        p.add(type());
        p.add(leaf(expect(TokenType.ID, "a parameter name")));
        if (check(TokenType.LBRACKET_DEL)) {
            p.add(leaf(advance()));
            p.add(leaf(expect(TokenType.RBRACKET_DEL, "']' after '[' in an array parameter")));
        }
        return p;
    }

    // ---------------------------------------------------------------- instance-first statements

    /** MoldDecl -> "mold" "named" ID "{" { FieldInit | FunctionDecl } "}" */
    private Node moldDecl() {
        Node m = new Node("MoldDecl");
        m.add(leaf(advance()));                                            // mold
        m.add(leaf(expectWord("named", "'named' after 'mold'")));
        m.add(leaf(expect(TokenType.ID, "the mold's name")));
        m.add(leaf(expect(TokenType.LBRACE_DEL, "'{' to open the mold")));
        while (!check(TokenType.RBRACE_DEL) && !atEnd()) {
            int start = pos;
            try {
                m.add(moldMember());
            } catch (ParseError e) {
                m.add(recover(e, start));
            }
        }
        m.add(leaf(expect(TokenType.RBRACE_DEL, "'}' to close the mold")));
        return m;
    }

    /** A mold member: FieldInit or FunctionDecl. */
    private Node moldMember() {
        boolean looksLikeFunction = peekType(1) == TokenType.ID && peekType(2) == TokenType.LPAREN_DEL;
        if (check(TokenType.ID)) {
            if (peekType(1) == TokenType.ASSIGN_OP) {
                return fieldInit();                                        // Health = 50;
            }
            if (looksLikeFunction) {
                return functionDecl();                                     // Enemy clone() { ... }
            }
            Token name = advance();
            throw error("'=' after the field name '" + name.getLexeme() + "'");
        }
        if (checkWord("void") || (isTypeStart() && looksLikeFunction)) {
            return functionDecl();
        }
        if (isTypeStart()) {
            throw errorMessage("mold fields are written without a type, like  Health = 50;");
        }
        throw error("a field (like  Health = 50;) or a function inside the mold");
    }

    /** FieldInit -> ID "=" FieldValue ";" */
    private Node fieldInit() {
        Node f = new Node("FieldInit");
        f.add(leaf(advance()));                                            // field name
        f.add(leaf(advance()));                                            // =
        f.add(fieldValue());
        f.add(expectSemicolon("after the field value"));
        return f;
    }

    /** FieldValue -> [ "-" ] ( INT_LIT | FLOAT_LIT ) | STR_LIT | CHAR_LIT | BOOL_LIT */
    private Node fieldValue() {
        Node v = new Node("FieldValue");
        if (check(TokenType.SUB_OP) && (peekType(1) == TokenType.INT_LIT || peekType(1) == TokenType.FLOAT_LIT)) {
            v.add(leaf(advance()));
            if (check(TokenType.INT_LIT)) {
                negatedInts.add(peek());
            }
        }
        Token t = peek();
        if (t != null) {
            switch (t.getType()) {
                case INT_LIT:
                    checkIntRange(t);
                    return v.add(leaf(advance()));
                case FLOAT_LIT:
                    return v.add(leaf(advance()));
                case STR_LIT:
                case BOOL_LIT:
                    return v.add(leaf(advance()));
                case CHAR_LIT:
                    checkCharLiteral(t);
                    return v.add(leaf(advance()));
                case NULL_LIT:
                    throw errorMessage("a mold field cannot be null; give it a literal value so its type can be inferred");
                default:
                    break;
            }
        }
        throw error("a literal value (mold fields must be literals)");
    }

    /** BlueprintDecl -> "blueprint" ID "from" ID */
    private Node blueprintDecl() {
        Node b = new Node("BlueprintDecl");
        b.add(leaf(advance()));                                            // blueprint
        b.add(leaf(expect(TokenType.ID, "the blueprint's name")));
        b.add(leaf(expectWord("from", "'from' after the blueprint's name")));
        b.add(leaf(expect(TokenType.ID, "the name of the mold to extract from")));
        b.add(expectSemicolon("after the blueprint declaration"));
        return b;
    }

    // ---------------------------------------------------------------- assignment and calls

    /** Assignment ";" or CallOrIncDec ";" */
    private Node assignmentOrCallStmt() {
        Node n = assignmentOrCall();
        n.add(expectSemicolon("at the end of the statement"));
        return n;
    }

    /**
     * Assignment  -> Target AssignOp Expr
     * CallOrIncDec -> a call (showWarning(), boss.takeDamage(10)) or ++/-- (i++, --i)
     */
    private Node assignmentOrCall() {
        if (check(TokenType.INC_OP) || check(TokenType.DEC_OP)) {         // ++i or --i
            Node s = new Node("IncDecStmt");
            Token op = advance();
            s.add(leaf(op));
            Node target = postfix();
            if (!isTarget()) {
                throw errorAtLine(op.getLine(), "'" + op.getLexeme() + "' must be applied to a variable, a field or an array element");
            }
            return s.add(target);
        }
        Token first = peek();
        Node target = postfix();
        if (isAssignOp()) {
            if (!isTarget()) {
                throw errorAtLine(first.getLine(),
                        "the left side of an assignment must be a variable, a field or an array element");
            }
            Node a = new Node("Assignment");
            a.add(target);
            a.add(leaf(advance()));
            a.add(expr());
            return a;
        }
        if (lastEndsWithCallOrIncDec) {
            return new Node(lastHasIncDec && !lastHasCall ? "IncDecStmt" : "CallStmt").add(target);
        }
        throw error("an assignment operator, a call or ++/-- (only assignments, calls and ++/-- can be statements)");
    }

    /** True if the last postfix expression can be assigned to: ID { "." ID | "[" Expr "]" } */
    private boolean isTarget() {
        return lastStartsWithId && !lastHasCall && !lastHasIncDec;
    }

    // ---------------------------------------------------------------- input/output and control flow

    /** PrintStmt -> "print" "(" Expr ")" ";" */
    private Node printStmt() {
        Node p = new Node("PrintStmt");
        p.add(leaf(advance()));                                            // print
        p.add(leaf(expect(TokenType.LPAREN_DEL, "'(' after 'print'")));
        p.add(expr());
        p.add(leaf(expect(TokenType.RPAREN_DEL, "')' to close print")));
        p.add(expectSemicolon("after print(...)"));
        return p;
    }

    /** IfStmt -> "if" "(" Expr ")" [ "then" ] Block { "else" "if" "(" Expr ")" [ "then" ] Block } [ "else" Block ] */
    private Node ifStmt() {
        Node s = new Node("IfStmt");
        s.add(leaf(advance()));                                            // if
        condition(s, "if");
        while (checkWord("else") && peekWordIs(1, "if")) {
            Node elseIf = new Node("ElseIfClause");
            elseIf.add(leaf(advance()));                                   // else
            elseIf.add(leaf(advance()));                                   // if
            condition(elseIf, "else if");
            s.add(elseIf);
        }
        if (checkWord("else")) {
            Node els = new Node("ElseClause");
            els.add(leaf(advance()));
            els.add(block());
            s.add(els);
        }
        return s;
    }

    /** "(" Expr ")" [ "then" ] Block, shared by if and else if. */
    private void condition(Node into, String word) {
        into.add(leaf(expect(TokenType.LPAREN_DEL, "'(' after '" + word + "'")));
        into.add(expr());
        into.add(leaf(expect(TokenType.RPAREN_DEL, "')' to close the condition")));
        if (checkWord("then")) {
            into.add(leaf(advance()));
        }
        into.add(block());
    }

    /** WhileStmt -> "while" "(" Expr ")" Block */
    private Node whileStmt() {
        Node s = new Node("WhileStmt");
        s.add(leaf(advance()));
        s.add(leaf(expect(TokenType.LPAREN_DEL, "'(' after 'while'")));
        s.add(expr());
        s.add(leaf(expect(TokenType.RPAREN_DEL, "')' to close the condition")));
        s.add(block());
        return s;
    }

    /** ForStmt -> "for" "(" [ ForInit ] ";" [ Expr ] ";" [ ForUpdate ] ")" Block */
    private Node forStmt() {
        Node s = new Node("ForStmt");
        s.add(leaf(advance()));
        s.add(leaf(expect(TokenType.LPAREN_DEL, "'(' after 'for'")));
        if (!check(TokenType.EOS_DEL)) {
            Node init = new Node("ForInit");
            if (isTypeStart() && !(check(TokenType.ID) && peekType(1) != TokenType.ID)) {
                init.add(declaration());
            } else {
                init.add(assignmentOrCall());
            }
            s.add(init);
        }
        s.add(leaf(expect(TokenType.EOS_DEL, "';' after the for loop's initialization")));
        if (!check(TokenType.EOS_DEL)) {
            s.add(new Node("ForCondition").add(expr()));
        }
        s.add(leaf(expect(TokenType.EOS_DEL, "';' after the for loop's condition")));
        if (!check(TokenType.RPAREN_DEL)) {
            s.add(new Node("ForUpdate").add(assignmentOrCall()));
        }
        s.add(leaf(expect(TokenType.RPAREN_DEL, "')' to close the for loop header")));
        s.add(block());
        return s;
    }

    /** "break" ";" | "continue" ";" */
    private Node jumpStmt() {
        Token t = advance();
        Node s = new Node(t.getLexeme().equals("break") ? "BreakStmt" : "ContinueStmt");
        s.add(leaf(t));
        s.add(expectSemicolon("after '" + t.getLexeme() + "'"));
        return s;
    }

    /** "return" [ Expr ] ";" */
    private Node returnStmt() {
        Node s = new Node("ReturnStmt");
        s.add(leaf(advance()));
        if (!check(TokenType.EOS_DEL)) {
            s.add(expr());
        }
        s.add(expectSemicolon("after the return value"));
        return s;
    }

    /** Block -> "{" { Statement } "}" */
    private Node block() {
        if (checkWord("then")) {
            throw errorMessage("noise word 'then' can only come after the condition of an if or else if");
        }
        Node b = new Node("Block");
        b.add(leaf(expect(TokenType.LBRACE_DEL, "'{' to open the block")));
        blockDepth++;
        try {
            while (!check(TokenType.RBRACE_DEL) && !atEnd()) {
                b.add(statement());
            }
        } finally {
            blockDepth--;
        }
        b.add(leaf(expect(TokenType.RBRACE_DEL, "'}' to close the block")));
        return b;
    }

    // ---------------------------------------------------------------- expressions (Section 10 precedence)

    /** Expr -> OrExpr */
    private Node expr() {
        return orExpr();
    }

    /** OrExpr -> AndExpr { "||" AndExpr } */
    private Node orExpr() {
        Node left = andExpr();
        if (!check(TokenType.OR_OP)) return left;
        Node n = new Node("OrExpr").add(left);
        while (check(TokenType.OR_OP)) {
            n.add(leaf(advance()));
            n.add(andExpr());
        }
        return n;
    }

    /** AndExpr -> EqExpr { "&&" EqExpr } */
    private Node andExpr() {
        Node left = eqExpr();
        if (!check(TokenType.AND_OP)) return left;
        Node n = new Node("AndExpr").add(left);
        while (check(TokenType.AND_OP)) {
            n.add(leaf(advance()));
            n.add(eqExpr());
        }
        return n;
    }

    /** EqExpr -> RelExpr { ( "==" | "!=" ) RelExpr } */
    private Node eqExpr() {
        Node left = relExpr();
        if (!check(TokenType.EQ_OP) && !check(TokenType.NE_OP)) return left;
        Node n = new Node("EqExpr").add(left);
        while (check(TokenType.EQ_OP) || check(TokenType.NE_OP)) {
            n.add(leaf(advance()));
            n.add(relExpr());
        }
        return n;
    }

    /** RelExpr -> AddExpr { ( "<" | "<=" | ">" | ">=" ) AddExpr } */
    private Node relExpr() {
        Node left = addExpr();
        if (!isRelOp()) return left;
        Node n = new Node("RelExpr").add(left);
        while (isRelOp()) {
            n.add(leaf(advance()));
            n.add(addExpr());
        }
        return n;
    }

    /** AddExpr -> MulExpr { ( "+" | "-" ) MulExpr } */
    private Node addExpr() {
        Node left = mulExpr();
        if (!check(TokenType.ADD_OP) && !check(TokenType.SUB_OP)) return left;
        Node n = new Node("AddExpr").add(left);
        while (check(TokenType.ADD_OP) || check(TokenType.SUB_OP)) {
            n.add(leaf(advance()));
            n.add(mulExpr());
        }
        return n;
    }

    /** MulExpr -> Unary { ( "*" | "/" | "%" ) Unary } */
    private Node mulExpr() {
        Node left = unary();
        if (!check(TokenType.MUL_OP) && !check(TokenType.DIV_OP) && !check(TokenType.MOD_OP)) return left;
        Node n = new Node("MulExpr").add(left);
        while (check(TokenType.MUL_OP) || check(TokenType.DIV_OP) || check(TokenType.MOD_OP)) {
            n.add(leaf(advance()));
            n.add(unary());
        }
        return n;
    }

    /** Unary -> ( "-" | "!" | "++" | "--" ) Unary | Power */
    private Node unary() {
        if (check(TokenType.SUB_OP) || check(TokenType.NOT_OP) || check(TokenType.INC_OP) || check(TokenType.DEC_OP)) {
            Node n = new Node("UnaryExpr");
            Token op = advance();
            n.add(leaf(op));
            if (op.getType() == TokenType.SUB_OP && check(TokenType.INT_LIT)) {
                negatedInts.add(peek());                    // -2147483648 fits in an int
            }
            n.add(unary());
            return n;
        }
        return power();
    }

    /** Power -> Postfix [ "**" Unary ]   (right-to-left) */
    private Node power() {
        Node base = postfix();
        if (!check(TokenType.EXP_OP)) return base;
        Node n = new Node("PowerExpr").add(base);
        n.add(leaf(advance()));
        n.add(unary());
        return n;
    }

    /** Postfix -> Primary { "." ID | "(" [ Args ] ")" | "[" Expr "]" } [ "++" | "--" ] */
    private Node postfix() {
        boolean startsWithId = check(TokenType.ID);
        Node primary = primary();
        Node n = new Node("PostfixExpr").add(primary);
        boolean hasSuffix = false;
        boolean hasCall = false;
        boolean hasIncDec = false;
        boolean endsWithCall = false;
        while (true) {
            if (check(TokenType.DOT_DEL)) {
                Node member = new Node("Member");
                member.add(leaf(advance()));
                member.add(leaf(expect(TokenType.ID, "a field or method name after '.'")));
                n.add(member);
                endsWithCall = false;
            } else if (check(TokenType.LPAREN_DEL)) {
                Node call = new Node("Call");
                call.add(leaf(advance()));
                if (!check(TokenType.RPAREN_DEL)) {
                    call.add(args());
                }
                call.add(leaf(expect(TokenType.RPAREN_DEL, "')' to close the argument list")));
                n.add(call);
                hasCall = true;
                endsWithCall = true;
            } else if (check(TokenType.LBRACKET_DEL)) {
                Node index = new Node("Index");
                index.add(leaf(advance()));
                index.add(expr());
                index.add(leaf(expect(TokenType.RBRACKET_DEL, "']' to close the array index")));
                n.add(index);
                endsWithCall = false;
            } else {
                break;
            }
            hasSuffix = true;
        }
        if (check(TokenType.INC_OP) || check(TokenType.DEC_OP)) {
            n.add(leaf(advance()));
            hasSuffix = true;
            hasIncDec = true;
            endsWithCall = true;
        }
        lastStartsWithId = startsWithId;
        lastHasCall = hasCall;
        lastHasIncDec = hasIncDec;
        lastEndsWithCallOrIncDec = endsWithCall;
        return hasSuffix ? n : primary;
    }

    /** Args -> Expr { "," Expr } */
    private Node args() {
        Node a = new Node("Args");
        a.add(expr());
        while (check(TokenType.COMMA_DEL)) {
            a.add(leaf(advance()));
            a.add(expr());
        }
        return a;
    }

    /** Primary -> literal | ID | "(" Expr ")" | "scan" "(" ")" | NewExpr */
    private Node primary() {
        Token t = peek();
        if (t == null) {
            throw error("an expression");
        }
        switch (t.getType()) {
            case INT_LIT:
                checkIntRange(t);
                return leaf(advance());
            case CHAR_LIT:
                checkCharLiteral(t);
                return leaf(advance());
            case FLOAT_LIT:
            case STR_LIT:
            case BOOL_LIT:
            case NULL_LIT:
            case ID:
                return leaf(advance());
            case LPAREN_DEL: {
                Node g = new Node("Group");
                g.add(leaf(advance()));
                g.add(expr());
                g.add(leaf(expect(TokenType.RPAREN_DEL, "')' to close the parentheses")));
                return g;
            }
            case RES_WORD:
                if (t.getLexeme().equals("scan")) {
                    Node s = new Node("ScanExpr");
                    s.add(leaf(advance()));
                    s.add(leaf(expect(TokenType.LPAREN_DEL, "'(' after 'scan'")));
                    s.add(leaf(expect(TokenType.RPAREN_DEL, "')' after 'scan(' (scan takes no arguments)")));
                    return s;
                }
                if (t.getLexeme().equals("new")) {
                    return newExpr();
                }
                break;
            default:
                break;
        }
        throw error("an expression");
    }

    /** NewExpr -> "new" "instance" ID ( "(" ")" | "with" "(" FieldArg { "," FieldArg } ")" ) */
    private Node newExpr() {
        Node n = new Node("NewExpr");
        n.add(leaf(advance()));                                            // new
        n.add(leaf(expectWord("instance", "'instance' after 'new'")));
        n.add(leaf(expect(TokenType.ID, "the blueprint's name")));
        if (check(TokenType.LPAREN_DEL)) {
            n.add(leaf(advance()));
            if (!check(TokenType.RPAREN_DEL)) {
                throw errorMessage("use 'with (...)' to give field values, like  new instance Enemy with (Health: 500)");
            }
            n.add(leaf(advance()));
            return n;
        }
        if (checkWord("with")) {
            n.add(leaf(advance()));
            n.add(leaf(expect(TokenType.LPAREN_DEL, "'(' after 'with'")));
            n.add(fieldArg());
            while (check(TokenType.COMMA_DEL)) {
                n.add(leaf(advance()));
                n.add(fieldArg());
            }
            n.add(leaf(expect(TokenType.RPAREN_DEL, "')' to close the field values")));
            return n;
        }
        throw error("'()' or 'with (...)' after the blueprint's name");
    }

    /** FieldArg -> ID ":" Expr */
    private Node fieldArg() {
        Node f = new Node("FieldArg");
        f.add(leaf(expect(TokenType.ID, "a field name")));
        f.add(leaf(expect(TokenType.COLON_DEL, "':' after the field name")));
        f.add(expr());
        return f;
    }

    // ---------------------------------------------------------------- checks that do not stop parsing

    /** '' passes the lexer as CHAR_LIT; the syntax analyzer rejects it (professor's rule). */
    private void checkCharLiteral(Token t) {
        if (t.getLexeme().equals("''")) {
            report(Diagnostic.Kind.ERROR, t.getLine(),
                    "character literal is empty; it must hold one character or one escape sequence");
        }
    }

    /** Integer size is a warning, not an error: the parse tree is still built. */
    private void checkIntRange(Token t) {
        BigInteger value = new BigInteger(t.getLexeme());
        BigInteger limit = negatedInts.contains(t) ? INT_MIN_MAGNITUDE : INT_MAX;
        if (value.compareTo(limit) > 0) {
            report(Diagnostic.Kind.WARNING, t.getLine(), "integer literal " + t.getLexeme()
                    + " is outside the int range (-2147483648 to 2147483647)");
        }
    }

    // ---------------------------------------------------------------- token helpers

    private boolean atEnd() {
        return pos >= tokens.size();
    }

    private Token peek() {
        return atEnd() ? null : tokens.get(pos);
    }

    private TokenType peekType(int ahead) {
        int i = pos + ahead;
        return i < tokens.size() ? tokens.get(i).getType() : null;
    }

    private boolean peekWordIs(int ahead, String word) {
        int i = pos + ahead;
        return i < tokens.size() && isWord(tokens.get(i), word);
    }

    private Token advance() {
        return tokens.get(pos++);
    }

    private boolean check(TokenType type) {
        return !atEnd() && tokens.get(pos).getType() == type;
    }

    /** True if the next token is the reserved or noise word w. */
    private boolean checkWord(String w) {
        return !atEnd() && isWord(tokens.get(pos), w);
    }

    private static boolean isWord(Token t, String w) {
        return (t.getType() == TokenType.RES_WORD || t.getType() == TokenType.NOISE_WORD) && t.getLexeme().equals(w);
    }

    /** True if the next token can start a Type (a type word or a blueprint name). */
    private boolean isTypeStart() {
        Token t = peek();
        return t != null && (t.getType() == TokenType.ID
                || (t.getType() == TokenType.RES_WORD && TYPE_WORDS.contains(t.getLexeme())));
    }

    private boolean isAssignOp() {
        return check(TokenType.ASSIGN_OP) || check(TokenType.ADD_ASG_OP) || check(TokenType.SUB_ASG_OP)
                || check(TokenType.MUL_ASG_OP) || check(TokenType.DIV_ASG_OP) || check(TokenType.MOD_ASG_OP);
    }

    private boolean isRelOp() {
        return check(TokenType.LT_OP) || check(TokenType.LE_OP) || check(TokenType.GT_OP) || check(TokenType.GE_OP);
    }

    private static Node leaf(Token t) {
        return new Node(t);
    }

    private Token expect(TokenType type, String what) {
        if (check(type)) {
            return advance();
        }
        throw error(what);
    }

    private Token expectWord(String word, String what) {
        if (checkWord(word)) {
            return advance();
        }
        throw error(what);
    }

    /** A missing ';' is reported on the line of the token before it, where the semicolon belongs. */
    private Node expectSemicolon(String where) {
        if (check(TokenType.EOS_DEL)) {
            return leaf(advance());
        }
        if (checkWord("then")) {
            throw errorMessage("noise word 'then' can only come after the condition of an if or else if");
        }
        int line = pos > 0 ? tokens.get(pos - 1).getLine() : currentLine();
        throw errorAtLine(line, "expected ';' " + where + ", but found " + found());
    }

    // ---------------------------------------------------------------- error helpers

    private int currentLine() {
        return atEnd() ? lastLine : peek().getLine();
    }

    private String found() {
        if (atEnd()) {
            return "the end of the file";
        }
        return "'" + ClayLexer.displayLexeme(peek().getLexeme()) + "'";
    }

    /** "expected X, but found Y" */
    private ParseError error(String expected) {
        return errorAtLine(currentLine(), "expected " + expected + ", but found " + found());
    }

    /** A custom message at the current token. */
    private ParseError errorMessage(String message) {
        return errorAtLine(currentLine(), message);
    }

    private ParseError errorAtLine(int line, String message) {
        return new ParseError(new Diagnostic(Diagnostic.Kind.ERROR, line, message), pos);
    }

    private void report(Diagnostic.Kind kind, int line, String message) {
        diagnostics.add(new Diagnostic(kind, line, message));
    }
}
