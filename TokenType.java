/**
 * Every token the CLAY lexer can produce (Section 12.a of the CLAY proposal).
 */
public enum TokenType {
    // Words (Sections 2, 4 and 5); RES_WORD covers keywords and data types
    RES_WORD,
    NOISE_WORD,
    ID,

    // Constants (Section 4.c)
    INT_LIT,
    FLOAT_LIT,
    STR_LIT,
    CHAR_LIT,
    BOOL_LIT,
    NULL_LIT,

    // Comments (Section 6)
    COMMENT,

    // Arithmetic operators (Section 3.a)
    ADD_OP,
    SUB_OP,
    MUL_OP,
    DIV_OP,
    MOD_OP,
    EXP_OP,
    INC_OP,
    DEC_OP,

    // Relational operators (Section 3.b)
    LT_OP,
    GT_OP,
    LE_OP,
    GE_OP,
    EQ_OP,
    NE_OP,

    // Logical operators (Section 3.b)
    NOT_OP,
    AND_OP,
    OR_OP,

    // Assignment operators (Section 3.c)
    ASSIGN_OP,
    ADD_ASG_OP,
    SUB_ASG_OP,
    MUL_ASG_OP,
    DIV_ASG_OP,
    MOD_ASG_OP,

    // Delimiters and brackets (Section 8)
    EOS_DEL,
    COMMA_DEL,
    COLON_DEL,
    DOT_DEL,
    LPAREN_DEL,
    RPAREN_DEL,
    LBRACE_DEL,
    RBRACE_DEL,
    LBRACKET_DEL,
    RBRACKET_DEL,

    // Any lexeme that matches no rule (Section 12.c)
    INVALID
}
