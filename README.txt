CLAY LEXICAL AND SYNTAX ANALYZER (Java)
Group 7 - CLAY: Shape Before You Build

REQUIREMENTS
  Java 8 or newer (JDK). Check with:  javac -version

HOW TO COMPILE AND RUN
  Open a terminal in this folder, then:

    javac *.java
    java Clay sample_program.cly

  java Clay runs the lexer and then the parser:
    1. The symbol table is printed and saved to symbol_table.txt.
    2. The parse tree, the errors and the warnings are printed and saved
       to parse_tree.txt.
  Both files are written in the same folder.

  To run the lexer alone (symbol table only):

    java ClayLexer demo.cly

  Only .cly files are accepted (.cly or .CLY). Any other file is rejected
  before reading, and no output file is created.

SAMPLE FILES
  sample_program.cly  A correct program that uses every kind of statement:
                      molds, blueprints, new instance, functions, arrays,
                      if / else if / else, for, while, print and scan.
                      Result: no errors.
  syntax_errors.cly   11 syntax errors and 1 warning, one per line, all
                      reported in one run (the table in paper Section 13.f).
  demo.cly            Produces all 44 token types, including 12 INVALID
                      lexemes at the end. The parser lists the INVALID
                      tokens as lexical errors and skips them.

FILES
  Clay.java        Main program: checks the input file, runs the lexer and
                   the parser, prints and saves both outputs.
  Parser.java      The recursive descent parser (paper Section 13). Each
                   grammar rule is one method with the same name, and the
                   rule is written in the comment above it.
  Node.java        One node of the parse tree: a rule such as <IfStmt>, or a
                   token such as RES_WORD: if. draw() prints the tree.
  Diagnostic.java  One message: a lexical error, a syntax error or a warning,
                   with its line number.
  ClayLexer.java   Lexer main program: checks the input file, runs the lexer,
                   prints the symbol table and saves symbol_table.txt (12.f).
  Lexer.java       The single DFA from paper Section 12.b, written as code:
                     nextState()  = the transition table (same state numbers as the paper)
                     acceptOf()   = the "Accepts" column
                     finish()     = reserved-word lookup and the 64-character limit at Q1
  Token.java       One row of the symbol table: token type, lexeme, line.
  TokenType.java   The 44 token types (paper Section 12.a).

HOW THE LEXER WORKS (for the defense)
  1. Blanks (space, tab, newline) are skipped; newlines increase the line count.
  2. From state Q0, the lexer follows one transition per character until no
     transition exists (longest match).
  3. It emits the token of the last accept state it passed, then starts again
     at Q0 with the next character.
  4. Invalid input ends in an accept state that gives INVALID, so the lexer
     lists it and keeps going instead of stopping.

HOW THE PARSER WORKS (for the defense)
  1. It takes the lexer's tokens. COMMENT tokens are removed; INVALID tokens
     are listed as lexical errors and skipped.
  2. parseProgram() calls statement() until the end of the file. Each rule
     method checks the next token, calls the methods of the rules inside it,
     and returns a Node, so the calls build the parse tree.
  3. When a token is not what the grammar expects, the method throws a
     ParseError with the line and the message.
  4. statement() catches it, reports it, skips to the end of the broken
     statement (panic mode), and goes on, so every error is found in one run.
  5. Two checks do not stop parsing: an empty character literal '' is an
     error, and an integer outside the int range is a warning.
