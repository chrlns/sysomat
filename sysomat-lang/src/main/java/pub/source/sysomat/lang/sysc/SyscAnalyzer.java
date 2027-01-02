/*
 * This file is part of Sys-O-Mat.
 *
 * Sys-O-Mat is free software: you can redistribute it and/or modify it
 * under the terms of the European Union Public Licence (EUPL) v1.2.
 * You may obtain a copy of the Licence at
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * SPDX-License-Identifier: EUPL-1.2
 */
package pub.source.sysomat.lang.sysc;

import pub.source.sysomat.lang.sysc.SyscExpression.Assign;
import pub.source.sysomat.lang.sysc.SyscExpression.Binary;
import pub.source.sysomat.lang.sysc.SyscExpression.BinaryOp;
import pub.source.sysomat.lang.sysc.SyscExpression.Call;
import pub.source.sysomat.lang.sysc.SyscExpression.CharLiteral;
import pub.source.sysomat.lang.sysc.SyscExpression.FieldAccess;
import pub.source.sysomat.lang.sysc.SyscExpression.Index;
import pub.source.sysomat.lang.sysc.SyscExpression.NumberLiteral;
import pub.source.sysomat.lang.sysc.SyscExpression.StringLiteral;
import pub.source.sysomat.lang.sysc.SyscExpression.Unary;
import pub.source.sysomat.lang.sysc.SyscExpression.UnaryOp;
import pub.source.sysomat.lang.sysc.SyscExpression.Variable;
import pub.source.sysomat.lang.sysc.SyscStatement.Block;
import pub.source.sysomat.lang.sysc.SyscStatement.ExpressionStatement;
import pub.source.sysomat.lang.sysc.SyscStatement.For;
import pub.source.sysomat.lang.sysc.SyscStatement.If;
import pub.source.sysomat.lang.sysc.SyscStatement.LocalDeclaration;
import pub.source.sysomat.lang.sysc.SyscStatement.Return;
import pub.source.sysomat.lang.sysc.SyscStatement.While;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The semantic analysis of the SysC stage 1 language (task T6.2):
 * types, visibility (scopes), array bounds for constant indices,
 * function signatures, return rules and constant global
 * initializers. Every error is a {@link SyscException} with line and
 * column taken from the AST node.
 *
 * <p>Type rules follow AGENTS.md section 5: {@code char} and
 * {@code int} interconvert in arithmetic and assignment; {@code u32}
 * is strict unsigned arithmetic with integer-literal constants;
 * pointer and {@code u32} comparisons are unsigned (a code generation
 * note, not a check here); arrays decay to pointers to their first
 * element when used as values. Struct values have no whole-value
 * operations, while scalar and pointer fields are accessible.</p>
 */
public final class SyscAnalyzer {

    /**
     * Register names reserved by the assembler (issue #209). A SysC
     * identifier with one of these names would be parsed as a register
     * by the assembler, making the global unreachable. Mirrors
     * Assembler.REGISTERS.
     */
    private static final Set<String> RESERVED_REGISTER_NAMES = Set.of(
            "eax", "ebx", "ecx", "edx", "ebp", "esp",
            "al", "bl", "cl", "dl",
            "cr0", "cr2", "cr3", "ksp");

    private final Map<String, SyscType> globals = new HashMap<>();
    private final Map<String, SyscFunction> functions = new HashMap<>();
    private final List<Map<String, SyscType>> scopes = new ArrayList<>();
    private final Set<Integer> usedVectors = new HashSet<>();
    private SyscFunction currentFunction;
    private boolean currentFunctionHasValue;
    /** Maximum AST depth for expression analysis (issue #152). */
    private static final int MAX_ANALYZE_DEPTH = 1000;
    private int analyzeDepth;

    private SyscAnalyzer() {
    }

    /**
     * Checks a parsed unit. Throws on the first semantic error.
     *
     * @param unit the unit produced by {@link SyscParser}
     * @throws SyscException with line and column of the offending node
     */
    public static void analyze(SyscUnit unit) throws SyscException {
        SyscAnalyzer analyzer = new SyscAnalyzer();
        analyzer.collect(unit);
        for (SyscGlobal global : unit.getGlobals()) {
            analyzer.analyzeGlobal(global);
        }
        for (SyscFunction function : unit.getFunctions()) {
            analyzer.analyzeFunction(function);
        }
        unit.setAnalyzed(true);
    }

    // ------------------------------------------------------------------
    // Collection phase: names must be unique before bodies are checked
    // ------------------------------------------------------------------

    private void collect(SyscUnit unit) throws SyscException {
        for (SyscGlobal global : unit.getGlobals()) {
            checkNotReservedRegisterName(global.getName(),
                    global.getLine(), global.getColumn());
            SyscType previous = globals.putIfAbsent(global.getName(), global.getType());
            if (previous != null) {
                throw error("global '" + global.getName() + "' is already declared",
                        global.getLine(), global.getColumn());
            }
        }
        for (SyscFunction function : unit.getFunctions()) {
            checkNotReservedRegisterName(function.getName(),
                    function.getLine(), function.getColumn());
            if (globals.containsKey(function.getName())) {
                throw error("'" + function.getName()
                        + "' is already declared as a global variable",
                        function.getLine(), function.getColumn());
            }
            SyscFunction previous = functions.putIfAbsent(function.getName(), function);
            if (previous != null) {
                throw error("function '" + function.getName() + "' is already declared",
                        function.getLine(), function.getColumn());
            }
        }
    }

    /**
     * Rejects identifiers that collide with assembler register names
     * (issue #209). The assembler resolves registers before symbols,
     * so a global named like a register would be unreachable.
     */
    private static void checkNotReservedRegisterName(String name, int line, int column)
            throws SyscException {
        if (RESERVED_REGISTER_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
            throw error("identifier '" + name
                    + "' collides with a CPU register name", line, column);
        }
    }

    // ------------------------------------------------------------------
    // Global declarations
    // ------------------------------------------------------------------

    private void analyzeGlobal(SyscGlobal global) throws SyscException {
        SyscType type = global.getType();
        if (type.getKind() == SyscType.Kind.VOID) {
            throw error("variable cannot be void", global.getLine(), global.getColumn());
        }
        checkArrayStorage(type, global.getLine(), global.getColumn());
        SyscExpression initializer = global.getInitializer();
        if (initializer != null && type.isArray()) {
            throw error("arrays cannot be initialized in this language stage",
                    global.getLine(), global.getColumn());
        }
        if (initializer != null && type.getKind() == SyscType.Kind.STRUCT) {
            throw error("whole-struct initializers are not supported",
                    global.getLine(), global.getColumn());
        }
        if (initializer == null) {
            return;
        }
        if (!isConstantExpression(initializer)) {
            throw error("global initializer must be a constant expression",
                    initializer.getLine(), initializer.getColumn());
        }
        SyscType valueType = expressionType(initializer);
        if (!assignable(initializer, valueType, type)) {
            throw error("cannot initialize '" + global.getName() + "' of type "
                    + type.describe() + " with " + valueType.describe(),
                    initializer.getLine(), initializer.getColumn());
        }
        checkConstantRange(initializer, type, initializer.getLine(),
                initializer.getColumn());
    }

    /**
     * Constant expressions of stage 1: number and character literals,
     * string literals (only for {@code char*}) and a negated number.
     */
    private boolean isConstantExpression(SyscExpression expression) {
        if (expression instanceof NumberLiteral || expression instanceof CharLiteral) {
            return true;
        }
        if (expression instanceof Unary) {
            Unary unary = (Unary) expression;
            return unary.getOp() == UnaryOp.NEG
                    && unary.getOperand() instanceof NumberLiteral;
        }
        return expression instanceof StringLiteral;
    }

    // ------------------------------------------------------------------
    // Functions
    // ------------------------------------------------------------------

    private void analyzeFunction(SyscFunction function) throws SyscException {
        SyscType returnType = function.getReturnType();
        if (returnType.getKind() == SyscType.Kind.STRUCT) {
            throw error("struct return values are not supported",
                    function.getLine(), function.getColumn());
        }
        if (function.getInterruptVector() >= 0) {
            if (usedVectors.contains(function.getInterruptVector())) {
                throw error("interrupt vector " + function.getInterruptVector()
                        + " is already used", function.getLine(), function.getColumn());
            }
            usedVectors.add(function.getInterruptVector());
            if (returnType.getKind() != SyscType.Kind.VOID || !function.getParameters().isEmpty()) {
                throw error("__interrupt handler must be void with no parameters",
                        function.getLine(), function.getColumn());
            }
        }
        currentFunction = function;
        currentFunctionHasValue = false;
        scopes.clear();
        pushScope();
        Set<String> parameterNames = new HashSet<>();
        for (SyscFunction.Parameter parameter : function.getParameters()) {
            if (parameter.getType().getKind() == SyscType.Kind.VOID) {
                throw error("parameter '" + parameter.getName() + "' cannot be void",
                        function.getLine(), function.getColumn());
            }
            if (parameter.getType().getKind() == SyscType.Kind.STRUCT) {
                throw error("struct parameters are not supported",
                        function.getLine(), function.getColumn());
            }
            if (!parameterNames.add(parameter.getName())) {
                throw error("duplicate parameter '" + parameter.getName() + "'",
                        function.getLine(), function.getColumn());
            }
            declare(parameter.getName(), parameter.getType(),
                    function.getLine(), function.getColumn());
        }
        analyzeBlock(function.getBody());
        popScope();
        if (returnType.getKind() != SyscType.Kind.VOID && !currentFunctionHasValue) {
            throw error("non-void function '" + function.getName()
                    + "' has no return statement with a value",
                    function.getLine(), function.getColumn());
        }
        currentFunction = null;
    }

    // ------------------------------------------------------------------
    // Statements
    // ------------------------------------------------------------------

    private void analyzeBlock(Block block) throws SyscException {
        pushScope();
        for (SyscStatement statement : block.getStatements()) {
            analyzeStatement(statement);
        }
        popScope();
    }

    private void analyzeStatement(SyscStatement statement) throws SyscException {
        if (statement instanceof Block) {
            analyzeBlock((Block) statement);
        } else if (statement instanceof If) {
            If iff = (If) statement;
            checkScalar(iff.getCondition(), "if condition");
            analyzeBody(iff.getThenBranch());
            if (iff.getElseBranch() != null) {
                analyzeBody(iff.getElseBranch());
            }
        } else if (statement instanceof While) {
            While loop = (While) statement;
            checkScalar(loop.getCondition(), "while condition");
            analyzeBody(loop.getBody());
        } else if (statement instanceof For) {
            analyzeFor((For) statement);
        } else if (statement instanceof Return) {
            analyzeReturn((Return) statement);
        } else if (statement instanceof LocalDeclaration) {
            analyzeLocalDeclaration((LocalDeclaration) statement);
        } else if (statement instanceof ExpressionStatement) {
            SyscExpression expression = ((ExpressionStatement) statement).getExpression();
            SyscType type = expressionType(expression);
            if (type.getKind() == SyscType.Kind.STRUCT) {
                throw error("whole-struct expressions are not supported",
                        expression.getLine(), expression.getColumn());
            }
        } else if (statement instanceof SyscStatement.AsmBlock) {
            // asm lines pass through; the code generator checks names.
        } else {
            throw new IllegalStateException("unknown statement " + statement);
        }
    }

    /** Analyzes a controlled body; a non-block body gets its own scope. */
    private void analyzeBody(SyscStatement body) throws SyscException {
        if (body instanceof Block) {
            analyzeBlock((Block) body);
        } else {
            pushScope();
            analyzeStatement(body);
            popScope();
        }
    }

    private void analyzeFor(For loop) throws SyscException {
        pushScope();
        if (loop.getInit() != null) {
            analyzeStatement(loop.getInit());
        }
        if (loop.getCondition() != null) {
            checkScalar(loop.getCondition(), "for condition");
        }
        if (loop.getStep() != null) {
            SyscType stepType = expressionType(loop.getStep());
            if (stepType.getKind() == SyscType.Kind.STRUCT) {
                throw error("whole-struct expressions are not supported",
                        loop.getStep().getLine(), loop.getStep().getColumn());
            }
        }
        analyzeBody(loop.getBody());
        popScope();
    }

    private void analyzeReturn(Return ret) throws SyscException {
        SyscType returnType = currentFunction.getReturnType();
        SyscExpression value = ret.getValue();
        if (returnType.getKind() == SyscType.Kind.VOID) {
            if (value != null) {
                throw error("void function must not return a value",
                        value.getLine(), value.getColumn());
            }
            return;
        }
        if (value == null) {
            throw error("non-void function must return a value",
                    ret.getLine(), ret.getColumn());
        }
        SyscType valueType = expressionType(value);
        if (valueType.getKind() == SyscType.Kind.VOID) {
            throw error("void expression cannot be returned as a value",
                    value.getLine(), value.getColumn());
        }
        if (!assignable(value, valueType, returnType)) {
            throw error("cannot return " + valueType.describe() + " as "
                    + returnType.describe(), value.getLine(), value.getColumn());
        }
        checkConstantRange(value, returnType, value.getLine(), value.getColumn());
        currentFunctionHasValue = true;
    }

    private void analyzeLocalDeclaration(LocalDeclaration declaration)
            throws SyscException {
        SyscType type = declaration.getType();
        if (type.getKind() == SyscType.Kind.VOID) {
            throw error("variable cannot be void",
                    declaration.getLine(), declaration.getColumn());
        }
        checkArrayStorage(type, declaration.getLine(), declaration.getColumn());
        SyscExpression initializer = declaration.getInitializer();
        if (initializer != null && type.getKind() == SyscType.Kind.STRUCT) {
            throw error("whole-struct initializers are not supported",
                    declaration.getLine(), declaration.getColumn());
        }
        if (initializer != null) {
            if (type.isArray()) {
                throw error("arrays cannot be initialized in this language stage",
                        declaration.getLine(), declaration.getColumn());
            }
            // The initializer is evaluated before the name enters the
            // scope, so 'int x = x;' refers to an outer x.
            SyscType valueType = expressionType(initializer);
            if (!assignable(initializer, valueType, type)) {
                throw error("cannot initialize '" + declaration.getName() + "' of type "
                        + type.describe() + " with " + valueType.describe(),
                        initializer.getLine(), initializer.getColumn());
            }
            checkConstantRange(initializer, type, initializer.getLine(),
                    initializer.getColumn());
        }
        declare(declaration.getName(), type, declaration.getLine(),
                declaration.getColumn());
    }

    // ------------------------------------------------------------------
    // Expressions
    // ------------------------------------------------------------------

    /**
     * Computes the type of an expression, checks it and stores it on
     * the node for the code generator.
     *
     * @return the type of the expression, possibly {@code void}
     */
    private SyscType expressionType(SyscExpression expression) throws SyscException {
        if (++analyzeDepth > MAX_ANALYZE_DEPTH) {
            analyzeDepth--;
            throw new SyscException("expression tree too deep (maximum "
                    + MAX_ANALYZE_DEPTH + ")",
                    expression.getLine(), expression.getColumn());
        }
        try {
            SyscType type = computeExpressionType(expression);
            expression.setAnalysisType(type);
            return type;
        } finally {
            analyzeDepth--;
        }
    }

    private SyscType computeExpressionType(SyscExpression expression)
            throws SyscException {
        if (expression instanceof NumberLiteral) {
            return SyscType.of(SyscType.Kind.INT);
        }
        if (expression instanceof CharLiteral) {
            return SyscType.of(SyscType.Kind.CHAR);
        }
        if (expression instanceof StringLiteral) {
            return SyscType.pointerTo(SyscType.of(SyscType.Kind.CHAR));
        }
        if (expression instanceof Variable) {
            return variableType((Variable) expression);
        }
        if (expression instanceof Call) {
            return callType((Call) expression);
        }
        if (expression instanceof Unary) {
            return unaryType((Unary) expression);
        }
        if (expression instanceof Binary) {
            return binaryType((Binary) expression);
        }
        if (expression instanceof Assign) {
            return assignType((Assign) expression);
        }
        if (expression instanceof Index) {
            return indexType((Index) expression);
        }
        if (expression instanceof FieldAccess) {
            return fieldType((FieldAccess) expression);
        }
        throw new IllegalStateException("unknown expression " + expression);
    }

    private SyscType variableType(Variable variable) throws SyscException {
        SyscType type = lookup(variable.getName());
        if (type != null) {
            return type;
        }
        if (functions.containsKey(variable.getName())) {
            throw error("'" + variable.getName() + "' is a function, not a variable",
                    variable.getLine(), variable.getColumn());
        }
        throw error("undeclared variable '" + variable.getName() + "'",
                variable.getLine(), variable.getColumn());
    }

    private SyscType fieldType(FieldAccess access) throws SyscException {
        SyscType baseType = expressionType(access.getBase());
        if (baseType.getKind() != SyscType.Kind.STRUCT || baseType.isArray()) {
            throw error("field access needs a struct expression, got "
                    + baseType.describe() + "; use (*pointer).field for pointers",
                    access.getLine(), access.getColumn());
        }
        SyscStruct definition = baseType.getStruct();
        SyscStruct.Field field = definition.getField(access.getFieldName());
        if (field == null) {
            throw error("unknown field '" + access.getFieldName() + "' in struct "
                    + definition.getName(), access.getLine(), access.getColumn());
        }
        return field.getType();
    }

    private SyscType callType(Call call) throws SyscException {
        SyscFunction function = functions.get(call.getName());
        if (function == null) {
            if (lookup(call.getName()) != null) {
                throw error("'" + call.getName() + "' is not a function",
                        call.getLine(), call.getColumn());
            }
            throw error("undeclared function '" + call.getName() + "'",
                    call.getLine(), call.getColumn());
        }
        List<SyscFunction.Parameter> parameters = function.getParameters();
        List<SyscExpression> arguments = call.getArguments();
        if (arguments.size() != parameters.size()) {
            throw error("function '" + call.getName() + "' expects "
                    + parameters.size() + " argument(s), got " + arguments.size(),
                    call.getLine(), call.getColumn());
        }
        for (int i = 0; i < arguments.size(); i++) {
            SyscExpression argument = arguments.get(i);
            SyscType valueType = expressionType(argument);
            SyscType parameterType = parameters.get(i).getType();
            if (valueType.getKind() == SyscType.Kind.VOID) {
                throw error("void expression passed as argument to '"
                        + call.getName() + "'", argument.getLine(), argument.getColumn());
            }
            if (!assignable(argument, valueType, parameterType)) {
                throw error("argument " + (i + 1) + " of '" + call.getName()
                        + "' expects " + parameterType.describe() + ", got "
                        + valueType.describe(), argument.getLine(), argument.getColumn());
            }
        }
        return function.getReturnType();
    }

    private SyscType unaryType(Unary unary) throws SyscException {
        SyscExpression operand = unary.getOperand();
        SyscType operandType = expressionType(operand);
        switch (unary.getOp()) {
            case NOT:
                checkScalar(operand, operandType, "unary !");
                return SyscType.of(SyscType.Kind.INT);
            case NEG:
                if (operandType.getKind() == SyscType.Kind.U32) {
                    throw error("unary - is not supported for u32",
                            operand.getLine(), operand.getColumn());
                }
                checkNumeric(operand, operandType, "unary -");
                return SyscType.of(SyscType.Kind.INT);
            case COMPLEMENT:
                checkNumeric(operand, operandType, "unary ~");
                return operandType.getKind() == SyscType.Kind.U32
                        ? SyscType.of(SyscType.Kind.U32)
                        : SyscType.of(SyscType.Kind.INT);
            case DEREF:
                if (operandType.getKind() != SyscType.Kind.POINTER) {
                    throw error("cannot dereference a " + operandType.describe()
                            + " expression", operand.getLine(), operand.getColumn());
                }
                return operandType.getElementType();
            case ADDRESS:
            default:
                return addressType(operand, operandType);
        }
    }

    private SyscType addressType(SyscExpression operand, SyscType operandType)
            throws SyscException {
        if (operand instanceof Variable) {
            String name = ((Variable) operand).getName();
            if (lookup(name) == null) {
                // Reuse the variable error path for consistent messages.
                variableType((Variable) operand);
            }
            if (operandType.isArray()) {
                throw error("cannot take the address of an array; use &"
                        + name + "[0] or the array name itself",
                        operand.getLine(), operand.getColumn());
            }
            return SyscType.pointerTo(operandType);
        }
        if (operand instanceof Index || operand instanceof FieldAccess) {
            return SyscType.pointerTo(expressionType(operand));
        }
        if (operand instanceof Unary
                && ((Unary) operand).getOp() == UnaryOp.DEREF) {
            // &*p is p again; the dereference node itself has the
            // pointed-to value type, not the pointer type.
            return expressionType(((Unary) operand).getOperand());
        }
        throw error("cannot take the address of this expression",
                operand.getLine(), operand.getColumn());
    }

    private SyscType binaryType(Binary binary) throws SyscException {
        BinaryOp op = binary.getOp();
        SyscExpression left = binary.getLeft();
        SyscExpression right = binary.getRight();
        SyscType leftType = expressionType(left);
        SyscType rightType = expressionType(right);
        switch (op) {
            case ADD:
            case SUB:
                return arithmeticType(op, left, right, leftType, rightType);
            case MUL:
            case DIV:
            case MOD:
                return numericBinaryType(left, right, leftType, rightType,
                        "multiplicative operator");
            case EQ:
            case NE:
            case LT:
            case LE:
            case GT:
            case GE:
                checkComparison(op, left, leftType, right, rightType);
                checkU32Operands(left, right, leftType, rightType, "comparison");
                return SyscType.of(SyscType.Kind.INT);
            case LOGIC_AND:
            case LOGIC_OR:
                checkScalar(left, leftType, "logical operator");
                checkScalar(right, rightType, "logical operator");
                return SyscType.of(SyscType.Kind.INT);
            case BIT_AND:
            case BIT_OR:
            case BIT_XOR:
            default:
                return numericBinaryType(left, right, leftType, rightType,
                        "bitwise operator");
        }
    }

    private SyscType arithmeticType(BinaryOp op, SyscExpression left, SyscExpression right,
            SyscType leftType, SyscType rightType) throws SyscException {
        boolean leftPointer = leftType.getKind() == SyscType.Kind.POINTER;
        boolean rightPointer = rightType.getKind() == SyscType.Kind.POINTER;
        if (leftPointer || rightPointer) {
            if (op == BinaryOp.SUB && leftPointer && rightPointer) {
                if (!leftType.equals(rightType)) {
                    throw error("cannot subtract " + leftType.describe() + " and "
                            + rightType.describe(), left.getLine(), left.getColumn());
                }
                return SyscType.of(SyscType.Kind.INT);
            }
            if (op == BinaryOp.SUB && !leftPointer && rightPointer) {
                throw error("pointer subtraction requires a pointer on the left",
                        left.getLine(), left.getColumn());
            }
            SyscType pointerType = leftPointer ? leftType : rightType;
            SyscType numberType = leftPointer ? rightType : leftType;
            if (pointerType.getKind() != SyscType.Kind.POINTER) {
                throw error("pointer arithmetic needs a pointer operand",
                        left.getLine(), left.getColumn());
            }
            checkNumeric(leftPointer ? right : left, numberType, "pointer arithmetic");
            if (numberType.getKind() == SyscType.Kind.U32) {
                throw error("u32 pointer offsets are not supported",
                        (leftPointer ? right : left).getLine(),
                        (leftPointer ? right : left).getColumn());
            }
            return pointerType;
        }
        checkNumeric(left, leftType, "arithmetic operator");
        checkNumeric(right, rightType, "arithmetic operator");
        if (leftType.getKind() == SyscType.Kind.U32
                || rightType.getKind() == SyscType.Kind.U32) {
            checkU32Operands(left, right, leftType, rightType, "arithmetic operator");
            return SyscType.of(SyscType.Kind.U32);
        }
        return SyscType.of(SyscType.Kind.INT);
    }

    private SyscType numericBinaryType(SyscExpression left, SyscExpression right,
            SyscType leftType, SyscType rightType, String context) throws SyscException {
        checkNumeric(left, leftType, context);
        checkNumeric(right, rightType, context);
        if (leftType.getKind() == SyscType.Kind.U32
                || rightType.getKind() == SyscType.Kind.U32) {
            checkU32Operands(left, right, leftType, rightType, context);
            return SyscType.of(SyscType.Kind.U32);
        }
        return SyscType.of(SyscType.Kind.INT);
    }

    private void checkU32Operands(SyscExpression left, SyscExpression right,
            SyscType leftType, SyscType rightType, String context) throws SyscException {
        if (leftType.getKind() != SyscType.Kind.U32
                && rightType.getKind() != SyscType.Kind.U32) {
            return;
        }
        boolean leftValid = leftType.getKind() == SyscType.Kind.U32
                || left instanceof NumberLiteral;
        boolean rightValid = rightType.getKind() == SyscType.Kind.U32
                || right instanceof NumberLiteral;
        if (!leftValid || !rightValid) {
            throw error(context + " requires u32 operands; "
                    + "an integer literal next to a u32 operand is treated as u32",
                    left.getLine(), left.getColumn());
        }
    }

    private static boolean isIntegerLiteral(SyscExpression expression) {
        return expression instanceof NumberLiteral;
    }

    private void checkComparison(BinaryOp op, SyscExpression left, SyscType leftType,
            SyscExpression right, SyscType rightType) throws SyscException {
        boolean leftPointer = leftType.getKind() == SyscType.Kind.POINTER;
        boolean rightPointer = rightType.getKind() == SyscType.Kind.POINTER;
        if (leftPointer != rightPointer) {
            throw error("cannot compare " + leftType.describe() + " with "
                    + rightType.describe(), left.getLine(), left.getColumn());
        }
        if (leftPointer) {
            // Pointer comparisons are unsigned (AGENTS.md section 5).
            if (!leftType.equals(rightType)) {
                throw error("cannot compare " + leftType.describe() + " with "
                        + rightType.describe(), left.getLine(), left.getColumn());
            }
            return;
        }
        checkNumeric(left, leftType, "comparison");
        checkNumeric(right, rightType, "comparison");
    }

    private SyscType assignType(Assign assign) throws SyscException {
        SyscExpression target = assign.getTarget();
        SyscExpression value = assign.getValue();
        SyscType valueType = expressionType(value);
        if (valueType.getKind() == SyscType.Kind.VOID) {
            throw error("void expression cannot be assigned",
                    value.getLine(), value.getColumn());
        }
        SyscType targetType = lvalueType(target);
        target.setAnalysisType(targetType);
        if (targetType.getKind() == SyscType.Kind.STRUCT) {
            throw error("whole-struct assignment is not supported",
                    target.getLine(), target.getColumn());
        }
        if (!assignable(value, valueType, targetType)) {
            throw error("cannot assign " + valueType.describe() + " to "
                    + targetType.describe(), value.getLine(), value.getColumn());
        }
        checkConstantRange(value, targetType, value.getLine(), value.getColumn());
        return targetType;
    }

    private SyscType indexType(Index index) throws SyscException {
        SyscExpression base = index.getBase();
        SyscExpression indexExpression = index.getIndex();
        SyscType baseType = expressionType(base);
        SyscType indexValueType = expressionType(indexExpression);
        checkNumeric(indexExpression, indexValueType, "array index");
        if (indexValueType.getKind() == SyscType.Kind.U32) {
            throw error("u32 array indices are not supported",
                    indexExpression.getLine(), indexExpression.getColumn());
        }
        SyscType elementType;
        if (baseType.isArray()) {
            elementType = baseType.arrayElement();
            Long position = tryConstantValue(indexExpression);
            if (position != null && (position < 0 || position >= baseType.getArraySize())) {
                throw error("index " + position + " is out of bounds for "
                        + baseType.describe(), indexExpression.getLine(),
                        indexExpression.getColumn());
            }
        } else if (baseType.getKind() == SyscType.Kind.POINTER) {
            elementType = baseType.getElementType();
        } else {
            throw error("cannot index a " + baseType.describe() + " expression",
                    base.getLine(), base.getColumn());
        }
        return elementType;
    }

    /**
     * Computes and checks the type of an lvalue expression (the left
     * side of an assignment or the operand of {@code &}).
     */
    private SyscType lvalueType(SyscExpression target) throws SyscException {
        if (target instanceof Variable) {
            SyscType type = variableType((Variable) target);
            if (type.isArray()) {
                throw error("cannot assign to the array '"
                        + ((Variable) target).getName() + "'",
                        target.getLine(), target.getColumn());
            }
            return type;
        }
        if (target instanceof Index) {
            // indexType checks the index, the constant bounds and the
            // base, and returns the element type.
            return indexType((Index) target);
        }
        if (target instanceof FieldAccess) {
            return fieldType((FieldAccess) target);
        }
        if (target instanceof Unary
                && ((Unary) target).getOp() == UnaryOp.DEREF) {
            Unary deref = (Unary) target;
            SyscType operandType = expressionType(deref.getOperand());
            if (operandType.getKind() != SyscType.Kind.POINTER) {
                throw error("cannot dereference a " + operandType.describe()
                        + " expression", deref.getOperand().getLine(),
                        deref.getOperand().getColumn());
            }
            return operandType.getElementType();
        }
        throw error("invalid assignment target", target.getLine(), target.getColumn());
    }

    // ------------------------------------------------------------------
    // Type predicates
    // ------------------------------------------------------------------

    private static boolean isNumeric(SyscType type) {
        return type.getKind() == SyscType.Kind.CHAR
                || type.getKind() == SyscType.Kind.INT
                || type.getKind() == SyscType.Kind.U32;
    }

    private static boolean isScalar(SyscType type) {
        return isNumeric(type) || type.getKind() == SyscType.Kind.POINTER;
    }

    /**
     * Whether a value of type {@code value} can be stored in a target
     * of type {@code target}; arrays decay, char and int
     * interconvert.
     */
    private static boolean assignable(SyscExpression expression, SyscType value,
            SyscType target) {
        SyscType valueType = value.decayed();
        if (target.getKind() == SyscType.Kind.U32 && !target.isArray()) {
            if (valueType.getKind() == SyscType.Kind.U32) {
                return true;
            }
            return isIntegerLiteral(expression) && constantValue(expression) >= 0;
        }
        if (valueType.getKind() == SyscType.Kind.U32
                || target.getKind() == SyscType.Kind.U32) {
            return false;
        }
        return assignable(value, target);
    }

    private static boolean assignable(SyscType value, SyscType target) {
        SyscType valueType = value.decayed();
        if (valueType.getKind() == SyscType.Kind.POINTER
                && target.getKind() == SyscType.Kind.POINTER) {
            return valueType.getElementType().equals(target.getElementType());
        }
        if (valueType.getKind() == SyscType.Kind.STRUCT
                || target.getKind() == SyscType.Kind.STRUCT) {
            return false;
        }
        if (valueType.getKind() == target.getKind()) {
            return !valueType.isArray();
        }
        if (valueType.getKind() == SyscType.Kind.U32
                || target.getKind() == SyscType.Kind.U32) {
            return false;
        }
        return isNumeric(valueType) && isNumeric(target);
    }

    private void checkScalar(SyscExpression expression, SyscType type, String context)
            throws SyscException {
        if (!isScalar(type.decayed())) {
            throw error(context + " needs a scalar expression, got "
                    + type.describe(), expression.getLine(), expression.getColumn());
        }
    }

    private void checkScalar(SyscExpression expression, String context)
            throws SyscException {
        checkScalar(expression, expressionType(expression), context);
    }

    private void checkNumeric(SyscExpression expression, SyscType type, String context)
            throws SyscException {
        if (!isNumeric(type.decayed())) {
            throw error(context + " needs a numeric expression, got "
                    + type.describe(), expression.getLine(), expression.getColumn());
        }
    }

    /**
     * Maximum number of elements in a single array declaration.
     * Bounds both the generator's slot/byte math (int overflow at
     * 4 * count) and the zero-data emission loop (OOM from a giant
     * StringBuilder). 1M elements = 4 MiB for int arrays, far beyond
     * typical teaching-exercise needs.
     */
    private static final int MAX_ARRAY_ELEMENTS = 1_000_000;

    /** Rejects array sizes that overflow the generator's math or OOM the emitter. */
    private void checkArrayStorage(SyscType type, int line, int column)
            throws SyscException {
        if (!type.isArray()) {
            return;
        }
        if (type.getArraySize() > MAX_ARRAY_ELEMENTS) {
            throw error("array size " + type.getArraySize()
                    + " exceeds the maximum of " + MAX_ARRAY_ELEMENTS + " elements",
                    line, column);
        }
        if (type.arrayElement().getKind() == SyscType.Kind.STRUCT) {
            long bytes = (long) type.getArraySize() * type.arrayElement().byteSize();
            if (bytes > Integer.MAX_VALUE - 3L) {
                throw error("struct array byte size exceeds the supported storage range",
                        line, column);
            }
        }
    }

    /**
     * Rejects constants that do not fit into a {@code char} target.
     */
    private void checkConstantRange(SyscExpression value, SyscType target,
            int line, int column) throws SyscException {
        if (target.isArray()) {
            return;
        }
        if (target.getKind() == SyscType.Kind.U32) {
            long constant = constantValue(value);
            if (constant < 0 || constant > 0xFFFFFFFFL) {
                throw error("constant " + constant + " is out of range for u32",
                        line, column);
            }
            return;
        }
        if (target.getKind() != SyscType.Kind.CHAR) {
            return;
        }
        long constant = constantValue(value);
        if (constant < 0 || constant > 255) {
            throw error("constant " + constant + " is out of range for char",
                    line, column);
        }
    }

    private static long constantValue(SyscExpression value) {
        if (value instanceof NumberLiteral) {
            return ((NumberLiteral) value).getValue();
        }
        if (value instanceof CharLiteral) {
            return ((CharLiteral) value).getValue();
        }
        if (value instanceof Unary
                && ((Unary) value).getOp() == UnaryOp.NEG
                && ((Unary) value).getOperand() instanceof NumberLiteral) {
            return -((NumberLiteral) ((Unary) value).getOperand()).getValue();
        }
        return 0;
    }

    /**
     * Evaluates a constant integer expression, including unary minus,
     * bitwise complement, logical not and constant binary arithmetic.
     * Returns {@code null} if the expression is not a compile-time
     * constant. Used for array index bounds checking (issue #206).
     */
    private static Long tryConstantValue(SyscExpression expression) {
        if (expression instanceof NumberLiteral) {
            return ((NumberLiteral) expression).getValue();
        }
        if (expression instanceof CharLiteral) {
            return (long) ((CharLiteral) expression).getValue();
        }
        if (expression instanceof Unary) {
            Unary unary = (Unary) expression;
            Long operand = tryConstantValue(unary.getOperand());
            if (operand == null) {
                return null;
            }
            switch (unary.getOp()) {
                case NEG:
                    return -operand;
                case COMPLEMENT:
                    return ~operand;
                case NOT:
                    return operand == 0 ? 1L : 0L;
                default:
                    return null;
            }
        }
        if (expression instanceof Binary) {
            Binary binary = (Binary) expression;
            Long left = tryConstantValue(binary.getLeft());
            Long right = tryConstantValue(binary.getRight());
            if (left == null || right == null) {
                return null;
            }
            switch (binary.getOp()) {
                case ADD:
                    return left + right;
                case SUB:
                    return left - right;
                case MUL:
                    return left * right;
                case DIV:
                    return right != 0 ? left / right : null;
                case MOD:
                    return right != 0 ? left % right : null;
                case BIT_AND:
                    return left & right;
                case BIT_OR:
                    return left | right;
                case BIT_XOR:
                    return left ^ right;
                default:
                    return null;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Scopes
    // ------------------------------------------------------------------

    private void pushScope() {
        scopes.add(new HashMap<>());
    }

    private void popScope() {
        scopes.remove(scopes.size() - 1);
    }

    private void declare(String name, SyscType type, int line, int column)
            throws SyscException {
        checkNotReservedRegisterName(name, line, column);
        Map<String, SyscType> current = scopes.get(scopes.size() - 1);
        if (current.containsKey(name)) {
            throw error("variable '" + name + "' is already declared in this scope",
                    line, column);
        }
        current.put(name, type);
    }

    private SyscType lookup(String name) {
        for (int i = scopes.size() - 1; i >= 0; i--) {
            SyscType type = scopes.get(i).get(name);
            if (type != null) {
                return type;
            }
        }
        return globals.get(name);
    }

    private static SyscException error(String message, int line, int column) {
        return new SyscException(message, line, column);
    }
}