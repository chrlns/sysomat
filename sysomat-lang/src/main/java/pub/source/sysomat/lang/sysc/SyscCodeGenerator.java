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

import pub.source.sysomat.lang.Loader;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The code generator of the SysC stage 1 language (tasks T6.3 and
 * T6.4). It turns an analyzed {@link SyscUnit} into Teneon T386-SX assembler
 * source text (AGENTS.md section 5) which the {@code Assembler} of
 * task T4.1 processes; every generated instruction line carries a
 * {@code ; sysc <line>} comment that maps it back to the source.
 *
 * <p>Calling convention (AGENTS.md section 5): arguments are pushed
 * right to left, the caller removes them after the call, the result
 * arrives in {@code eax}, and the callee preserves {@code ebx} and
 * {@code ebp}. The generated code never touches {@code ebx}; it uses
 * {@code eax}, {@code ecx} and {@code edx} as scratch registers.
 * Locals live in an {@code ebp}-relative frame, parameters at
 * {@code [ebp+8]} and above. Character values occupy full 4-byte
 * slots; loads use {@code movzx} and stores the low byte. Structs reserve
 * enough slots for their complete byte layout and use field byte offsets.</p>
 *
 * <p>The unit must have been checked by {@link SyscAnalyzer} first:
 * the generator reads the analysis types from the expression nodes.</p>
 */
public final class SyscCodeGenerator {

    /**
     * The canonical link-time address of a kernel module's {@code .text}.
     * The loader relocates this image into a dynamically assigned range
     * between this address and the MMIO base. {@code .data} follows at the
     * next page boundary, as for user programs.
     */
    public static final int KERNEL_MODULE_VA = Loader.KERNEL_MODULE_VA;

    private final StringBuilder out = new StringBuilder();
    private final List<String> dataLines = new ArrayList<>();
    private final Map<String, SyscGlobal> globals = new LinkedHashMap<>();
    private final Map<String, SyscFunction> functions = new LinkedHashMap<>();
    private final List<Map<String, Integer>> scopes = new ArrayList<>();
    private final Map<String, Integer> parameters = new LinkedHashMap<>();
    private int labelCounter;
    private int localSlots;
    private int stringCounter;
    private boolean currentFunctionIsHandler;
    private int currentInterruptVector = -1;
    /** Maximum AST depth for code generation (issue #152). */
    private static final int MAX_EMIT_DEPTH = 1000;
    private int emitDepth;

    private SyscCodeGenerator() {
    }

    /**
     * Generates the assembler source for a user program: the unit
     * plus a {@code _start} entry that calls {@code main} and exits
     * with its return value.
     *
     * @param unit an analyzed compilation unit
     * @return the assembler source text
     * @throws SyscException if {@code main} is missing or malformed,
     *         or the unit was not analyzed
     */
    public static String generate(SyscUnit unit) throws SyscException {
        return generate(unit, true);
    }

    /**
     * Generates the assembler source; {@code emitStart} controls
     * whether the {@code _start} entry and the {@code main} check are
     * produced (kernel modules of task T6.5 pass {@code false}).
     *
     * @param unit      an analyzed compilation unit
     * @param emitStart whether to emit the {@code _start} entry and
     *                  require a valid {@code main} function
     * @return the assembler source text
     * @throws SyscException if the unit was not analyzed, or in
     *         {@code emitStart} mode if {@code main} is missing or
     *         malformed, if {@code __kernel} or {@code __interrupt}
     *         functions are present, or if kernel-module mode contains a
     *         {@code __shared} global
     */
    public static String generate(SyscUnit unit, boolean emitStart) throws SyscException {
        if (!unit.isAnalyzed()) {
            throw new SyscException("Unit was not analyzed; call SyscAnalyzer.analyze() first",
                    0, 0);
        }
        SyscCodeGenerator generator = new SyscCodeGenerator();
        for (SyscGlobal global : unit.getGlobals()) {
            generator.globals.put(global.getName(), global);
        }
        for (SyscFunction function : unit.getFunctions()) {
            generator.functions.put(function.getName(), function);
        }
        if (emitStart) {
            for (SyscFunction function : unit.getFunctions()) {
                if (function.isKernel() || function.getInterruptVector() >= 0) {
                    throw new SyscException("__kernel and __interrupt"
                            + " functions require kernel module mode",
                            function.getLine(), function.getColumn());
                }
            }
            generator.emitStart(unit);
        } else {
            for (SyscGlobal global : unit.getGlobals()) {
                if (global.isShared()) {
                    throw new SyscException(
                            "__shared globals require a user program",
                            global.getLine(), global.getColumn());
                }
            }
            generator.emitModuleHeader();
        }
        for (SyscFunction function : unit.getFunctions()) {
            generator.emitFunction(function);
        }
        generator.emitData();
        return generator.out.toString();
    }

    // ------------------------------------------------------------------
    // Output helpers
    // ------------------------------------------------------------------

    private void emit(String instruction, int sourceLine) {
        out.append("    ").append(instruction);
        if (sourceLine > 0) {
            out.append("    ; sysc ").append(sourceLine);
        }
        out.append('\n');
    }

    private void emit(String instruction) {
        emit(instruction, 0);
    }

    private void emitExprInstruction(String instruction, SyscExpression node) {
        emit(instruction, node.getLine());
    }

    private void emitLabel(String label, SyscStatement statement) {
        emit(label + ":", statement.getLine());
    }

    private void emitStatementInstruction(String instruction,
            SyscStatement statement) {
        emit(instruction, statement.getLine());
    }

    private String newLabel() {
        return ".L" + (++labelCounter);
    }

    private String newStringLabel() {
        return ".Str" + (++stringCounter);
    }

    // ------------------------------------------------------------------
    // _start entry
    // ------------------------------------------------------------------

    private void emitStart(SyscUnit unit) throws SyscException {
        SyscFunction main = null;
        for (SyscFunction function : unit.getFunctions()) {
            if (function.getName().equals("main")) {
                main = function;
            }
        }
        if (main == null) {
            throw new SyscException("no main function", 1, 1);
        }
        if (!main.getParameters().isEmpty()) {
            throw new SyscException("main must not have parameters",
                    main.getLine(), main.getColumn());
        }
        out.append("section .text\n");
        out.append("_start:\n");
        emit("call main");
        emit("mov ebx, eax    ; exit code from main");
        emit("mov eax, 1      ; syscall exit");
        emit("int 0x80");
        emit("hlt");
    }

    /**
     * The header of a kernel module: {@code .text} at the canonical
     * link-time address and no {@code _start} entry. The loader applies
     * the installation delta before mapping the segments with kernel
     * permissions.
     */
    private void emitModuleHeader() {
        out.append("section .text\n");
        out.append("org 0x").append(Integer.toHexString(KERNEL_MODULE_VA))
                .append('\n');
    }

    // ------------------------------------------------------------------
    // Functions
    // ------------------------------------------------------------------

    private void emitFunction(SyscFunction function) {
        out.append(function.getName()).append(":\n");
        currentFunctionIsHandler = function.getInterruptVector() >= 0;
        currentInterruptVector = function.getInterruptVector();
        if (currentFunctionIsHandler) {
            // The trap frame holds eip, eflags and, on a ring switch,
            // the user stack; the scratch registers of the interrupted
            // context are not saved by the machine, so the handler
            // saves them itself (AGENTS.md section 4.3).
            emit("push eax", function.getLine());
            emit("push ecx", function.getLine());
            emit("push edx", function.getLine());
        }
        emit("push ebp", function.getLine());
        emit("mov ebp, esp", function.getLine());
        parameters.clear();
        int offset = 8;
        for (SyscFunction.Parameter parameter : function.getParameters()) {
            parameters.put(parameter.getName(), offset);
            offset += 4;
        }
        scopes.clear();
        pushScope();
        localSlots = 0;
        int count = countLocals(function.getBody());
        if (count > 0) {
            emit("sub esp, " + (4 * count), function.getLine());
        }
        emitBlock(function.getBody());
        emitEpilogue(function.getLine());
        popScope();
        parameters.clear();
        scopes.clear();
    }

    private void emitEpilogue(int sourceLine) {
        emit("mov esp, ebp", sourceLine);
        emit("pop ebp", sourceLine);
        if (currentFunctionIsHandler) {
            // Undo the register saves, then return through the trap
            // frame; iret restores eflags and eip and, on a ring
            // switch, the user stack.
            emit("pop edx", sourceLine);
            emit("pop ecx", sourceLine);
            emit("pop eax", sourceLine);
            if (hasErrorCode(currentInterruptVector)) {
                // 80386 convention (AGENTS.md section 4.3, docs/ISA.md
                // section 5.2): the error code sits below the saved eip
                // and esp points at it. iret does not know about it, so
                // the handler discards it before returning.
                emit("add esp, 4", sourceLine);
            }
            emit("iret", sourceLine);
        } else {
            emit("ret", sourceLine);
        }
    }

    /**
     * Whether the vector delivers an exception error code in the trap
     * frame (AGENTS.md section 4.3: vectors 8, 13 and 14 only).
     */
    private static boolean hasErrorCode(int vector) {
        return vector == 8 || vector == 13 || vector == 14;
    }

    /** Counts every local declaration in a statement tree. */
    private static int countLocals(SyscStatement statement) {
        int count = 0;
        if (statement instanceof Block) {
            for (SyscStatement inner : ((Block) statement).getStatements()) {
                count += countLocals(inner);
            }
        } else if (statement instanceof LocalDeclaration) {
            count = slotCount(((LocalDeclaration) statement).getType());
        } else if (statement instanceof If) {
            If iff = (If) statement;
            count += countLocals(iff.getThenBranch());
            if (iff.getElseBranch() != null) {
                count += countLocals(iff.getElseBranch());
            }
        } else if (statement instanceof While) {
            count += countLocals(((While) statement).getBody());
        } else if (statement instanceof For) {
            For loop = (For) statement;
            if (loop.getInit() != null) {
                count += countLocals(loop.getInit());
            }
            count += countLocals(loop.getBody());
        }
        return count;
    }

    // ------------------------------------------------------------------
    // Scopes and variable locations
    // ------------------------------------------------------------------

    private void pushScope() {
        scopes.add(new LinkedHashMap<>());
    }

    private void popScope() {
        scopes.remove(scopes.size() - 1);
    }

    private int allocateSlot(int count) {
        localSlots += count;
        return -4 * localSlots;
    }

    /**
     * The number of 4-byte slots a local declaration occupies: one for
     * scalars, the element count for scalar arrays, and the complete struct
     * byte size rounded up to slots for structs and struct arrays.
     */
    private static int slotCount(SyscType type) {
        if (type != null && type.isArray()) {
            SyscType element = type.arrayElement();
            if (element.getKind() == SyscType.Kind.STRUCT) {
                int bytes = type.getArraySize() * element.byteSize();
                return Math.max(1, (bytes + 3) / 4);
            }
            return Math.max(1, type.getArraySize());
        }
        if (type != null && type.getKind() == SyscType.Kind.STRUCT) {
            return Math.max(1, (type.byteSize() + 3) / 4);
        }
        return 1;
    }

    private static boolean isChar(SyscType type) {
        return type != null && !type.isArray()
                && type.getKind() == SyscType.Kind.CHAR;
    }

    private static boolean isU32(SyscType type) {
        return type != null && !type.isArray()
                && type.getKind() == SyscType.Kind.U32;
    }

    /** Emits the load of a variable value into {@code eax}. */
    private void emitLoadVariable(Variable variable) {
        String name = variable.getName();
        SyscType type = variable.getAnalysisType();
        Integer local = lookupLocal(name);
        if (local != null) {
            if (isChar(type)) {
                emitExprInstruction("movzx eax, byte [ebp" + signed(local) + "]",
                        variable);
            } else {
                emitExprInstruction("mov eax, [ebp" + signed(local) + "]", variable);
            }
            return;
        }
        Integer param = parameters.get(name);
        if (param != null) {
            if (isChar(type)) {
                emitExprInstruction("movzx eax, byte [ebp+" + param + "]", variable);
            } else {
                emitExprInstruction("mov eax, [ebp+" + param + "]", variable);
            }
            return;
        }
        SyscGlobal global = globals.get(name);
        if (global != null) {
            if (isChar(type)) {
                emitExprInstruction("movzx eax, byte [" + name + "]", variable);
            } else {
                emitExprInstruction("mov eax, [" + name + "]", variable);
            }
            return;
        }
        throw new IllegalStateException("undeclared variable " + name);
    }

    /** Emits the address of a variable (or array base) into {@code eax}. */
    private void emitAddressVariable(Variable variable) {
        String name = variable.getName();
        Integer local = lookupLocal(name);
        if (local != null) {
            emitExprInstruction("lea eax, [ebp" + signed(local) + "]", variable);
            return;
        }
        if (parameters.containsKey(name)) {
            emitExprInstruction("lea eax, [ebp+" + parameters.get(name) + "]",
                    variable);
            return;
        }
        emitExprInstruction("mov eax, " + name, variable);
    }

    private Integer lookupLocal(String name) {
        for (int i = scopes.size() - 1; i >= 0; i--) {
            Integer offset = scopes.get(i).get(name);
            if (offset != null) {
                return offset;
            }
        }
        return null;
    }

    private static String signed(int offset) {
        return offset >= 0 ? "+" + offset : String.valueOf(offset);
    }

    // ------------------------------------------------------------------
    // Statements
    // ------------------------------------------------------------------

    private void emitBlock(Block block) {
        pushScope();
        for (SyscStatement statement : block.getStatements()) {
            emitStatement(statement);
        }
        popScope();
    }

    private void emitStatement(SyscStatement statement) {
        if (statement instanceof Block) {
            emitBlock((Block) statement);
        } else if (statement instanceof If) {
            emitIf((If) statement);
        } else if (statement instanceof While) {
            emitWhile((While) statement);
        } else if (statement instanceof For) {
            emitFor((For) statement);
        } else if (statement instanceof Return) {
            emitReturn((Return) statement);
        } else if (statement instanceof LocalDeclaration) {
            emitLocalDeclaration((LocalDeclaration) statement);
        } else if (statement instanceof ExpressionStatement) {
            SyscExpression expression = ((ExpressionStatement) statement)
                    .getExpression();
            if (expression instanceof Assign) {
                emitAssignment((Assign) expression, false);
            } else {
                emitExpression(expression);
            }
        } else if (statement instanceof SyscStatement.AsmBlock) {
            for (String line : ((SyscStatement.AsmBlock) statement).getLines()) {
                out.append(line).append('\n');
            }
        } else {
            throw new IllegalStateException("unknown statement " + statement);
        }
    }

    private void emitIf(If iff) {
        emitExpression(iff.getCondition());
        emitStatementInstruction("test eax, eax", iff);
        String elseLabel = newLabel();
        String endLabel = newLabel();
        emitStatementInstruction("jz " + elseLabel, iff);
        emitStatement(iff.getThenBranch());
        if (iff.getElseBranch() != null) {
            emitStatementInstruction("jmp " + endLabel, iff);
            emitLabel(elseLabel, iff);
            emitStatement(iff.getElseBranch());
            emitLabel(endLabel, iff);
        } else {
            emitLabel(elseLabel, iff);
        }
    }

    private void emitWhile(While loop) {
        String topLabel = newLabel();
        String endLabel = newLabel();
        emitLabel(topLabel, loop);
        emitExpression(loop.getCondition());
        emitStatementInstruction("test eax, eax", loop);
        emitStatementInstruction("jz " + endLabel, loop);
        emitStatement(loop.getBody());
        emitStatementInstruction("jmp " + topLabel, loop);
        emitLabel(endLabel, loop);
    }

    private void emitFor(For loop) {
        String topLabel = newLabel();
        String endLabel = newLabel();
        // C semantics (issue #110): the for-init declaration is scoped
        // to the loop, matching SyscAnalyzer.analyzeFor. Without a
        // dedicated scope, a variable declared in the init would remain
        // visible to lookupLocal after the loop, diverging from the
        // analyzer's scoping rules.
        pushScope();
        if (loop.getInit() != null) {
            emitStatement(loop.getInit());
        }
        emitLabel(topLabel, loop);
        if (loop.getCondition() != null) {
            emitExpression(loop.getCondition());
            emitStatementInstruction("test eax, eax", loop);
            emitStatementInstruction("jz " + endLabel, loop);
        }
        emitStatement(loop.getBody());
        if (loop.getStep() != null) {
            if (loop.getStep() instanceof Assign) {
                emitAssignment((Assign) loop.getStep(), false);
            } else {
                emitExpression(loop.getStep());
            }
        }
        emitStatementInstruction("jmp " + topLabel, loop);
        emitLabel(endLabel, loop);
        popScope();
    }

    private void emitReturn(Return ret) {
        if (ret.getValue() != null) {
            emitExpression(ret.getValue());
        }
        emitEpilogue(ret.getLine());
    }

    private void emitLocalDeclaration(LocalDeclaration declaration) {
        int slot = allocateSlot(slotCount(declaration.getType()));
        scopes.get(scopes.size() - 1).put(declaration.getName(), slot);
        SyscExpression initializer = declaration.getInitializer();
        if (initializer != null) {
            emitExpression(initializer);
            if (isChar(declaration.getType())) {
                emitStatementInstruction("mov [ebp" + signed(slot) + "], al",
                        declaration);
            } else {
                emitStatementInstruction("mov [ebp" + signed(slot) + "], eax",
                        declaration);
            }
        }
    }

    // ------------------------------------------------------------------
    // Assignments
    // ------------------------------------------------------------------

    /**
     * Emits an assignment. {@code needResult} is true when the value
     * of the assignment is used (nested assignment or return).
     */
    private void emitAssignment(Assign assign, boolean needResult) {
        SyscExpression target = assign.getTarget();
        SyscExpression value = assign.getValue();
        if (target instanceof Variable
                && !(target.getAnalysisType() != null
                        && target.getAnalysisType().isArray())) {
            emitExpression(value);
            String name = ((Variable) target).getName();
            Integer local = lookupLocal(name);
            if (local != null) {
                storeToFrame(local, isChar(target.getAnalysisType()), assign);
                return;
            }
            Integer param = parameters.get(name);
            if (param != null) {
                storeToFrame(param, isChar(target.getAnalysisType()), assign);
                return;
            }
            emitExprInstruction("mov [" + name + "], "
                    + (isChar(target.getAnalysisType()) ? "al" : "eax"), assign);
            return;
        }
        // Index or dereference target: address first, then the value.
        emitLvalueAddress(target);
        emitExprInstruction("push eax", assign);
        emitExpression(value);
        emitExprInstruction("mov ecx, eax", assign);
        emitExprInstruction("pop eax", assign);
        String lowByte = isChar(target.getAnalysisType()) ? "cl" : "ecx";
        emitExprInstruction("mov [eax], " + lowByte, assign);
        if (needResult) {
            emitExprInstruction("mov eax, ecx", assign);
        }
    }

    /** Stores {@code eax} (or {@code al}) into an ebp-relative slot. */
    private void storeToFrame(int offset, boolean charTarget,
            SyscExpression assign) {
        emitExprInstruction("mov [ebp" + signed(offset) + "], "
                + (charTarget ? "al" : "eax"), assign);
    }

    // ------------------------------------------------------------------
    // Expressions
    // ------------------------------------------------------------------

    /** Emits an expression; the result arrives in {@code eax}. */
    private void emitExpression(SyscExpression expression) {
        if (++emitDepth > MAX_EMIT_DEPTH) {
            emitDepth--;
            throw new IllegalStateException("expression tree too deep (maximum "
                    + MAX_EMIT_DEPTH + ") at line " + expression.getLine());
        }
        try {
            emitExpressionInner(expression);
        } finally {
            emitDepth--;
        }
    }

    private void emitExpressionInner(SyscExpression expression) {
        if (expression instanceof NumberLiteral) {
            NumberLiteral literal = (NumberLiteral) expression;
            emitExprInstruction("mov eax, " + formatConstant(literal.getValue()),
                    expression);
        } else if (expression instanceof CharLiteral) {
            CharLiteral literal = (CharLiteral) expression;
            emitExprInstruction("mov eax, " + (literal.getValue() & 0xFF),
                    expression);
        } else if (expression instanceof StringLiteral) {
            String label = emitStringData(((StringLiteral) expression).getValue());
            emitExprInstruction("mov eax, " + label, expression);
        } else if (expression instanceof Variable) {
            Variable variable = (Variable) expression;
            SyscType type = variable.getAnalysisType();
            if (type != null && type.isArray()) {
                emitAddressVariable(variable);
            } else {
                emitLoadVariable(variable);
            }
        } else if (expression instanceof Call) {
            emitCall((Call) expression);
        } else if (expression instanceof Unary) {
            emitUnary((Unary) expression);
        } else if (expression instanceof Binary) {
            emitBinary((Binary) expression);
        } else if (expression instanceof Assign) {
            emitAssignment((Assign) expression, true);
        } else if (expression instanceof FieldAccess) {
            emitFieldLoad((FieldAccess) expression);
        } else if (expression instanceof Index) {
            emitIndexLoad((Index) expression);
        } else {
            throw new IllegalStateException("unknown expression " + expression);
        }
    }

    private void emitCall(Call call) {
        List<SyscExpression> arguments = call.getArguments();
        for (int i = arguments.size() - 1; i >= 0; i--) {
            emitExpression(arguments.get(i));
            emitExprInstruction("push eax", call);
        }
        emitExprInstruction("call " + call.getName(), call);
        if (!arguments.isEmpty()) {
            emitExprInstruction("add esp, " + (4 * arguments.size()), call);
        }
    }

    private void emitUnary(Unary unary) {
        UnaryOp op = unary.getOp();
        if (op == UnaryOp.ADDRESS) {
            emitLvalueAddress(unary.getOperand());
            return;
        }
        emitExpression(unary.getOperand());
        switch (op) {
            case NOT: {
                emitExprInstruction("test eax, eax", unary);
                String done = newLabel();
                emitExprInstruction("mov eax, 0", unary);
                emitExprInstruction("jne " + done, unary);
                emitExprInstruction("mov eax, 1", unary);
                emitExprInstruction(done + ":", unary);
                break;
            }
            case NEG:
                emitExprInstruction("neg eax", unary);
                break;
            case COMPLEMENT:
                emitExprInstruction("not eax", unary);
                break;
            case DEREF:
            default: {
                SyscType operandType = unary.getOperand().getAnalysisType();
                if (isChar(charElementType(operandType))) {
                    emitExprInstruction("movzx eax, byte [eax]", unary);
                } else {
                    emitExprInstruction("mov eax, [eax]", unary);
                }
                break;
            }
        }
    }

    private static SyscType charElementType(SyscType pointerType) {
        if (pointerType == null || pointerType.getKind() != SyscType.Kind.POINTER) {
            return null;
        }
        return pointerType.getElementType();
    }

    private void emitBinary(Binary binary) {
        BinaryOp op = binary.getOp();
        SyscExpression left = binary.getLeft();
        SyscExpression right = binary.getRight();
        SyscType leftType = left.getAnalysisType();
        SyscType rightType = right.getAnalysisType();
        boolean leftPointer = leftType != null
                && leftType.getKind() == SyscType.Kind.POINTER;
        boolean rightPointer = rightType != null
                && rightType.getKind() == SyscType.Kind.POINTER;

        if ((op == BinaryOp.ADD || op == BinaryOp.SUB)
                && (leftPointer || rightPointer)) {
            emitPointerArithmetic(binary, op, leftPointer, leftType, rightType);
            return;
        }

        // Logical operators short-circuit: emitLogic evaluates each
        // operand at most once. Dispatch before the eager two-operand
        // prelude below, which would otherwise evaluate both sides
        // twice (issue #146).
        if (op == BinaryOp.LOGIC_AND) {
            emitLogic(binary, true);
            return;
        }
        if (op == BinaryOp.LOGIC_OR) {
            emitLogic(binary, false);
            return;
        }

        emitExpression(left);
        emitExprInstruction("push eax", binary);
        emitExpression(right);
        emitExprInstruction("mov ecx, eax", binary);
        emitExprInstruction("pop eax", binary);

        switch (op) {
            case ADD:
                emitExprInstruction("add eax, ecx", binary);
                break;
            case SUB:
                emitExprInstruction("sub eax, ecx", binary);
                break;
            case MUL:
                emitExprInstruction("imul eax, ecx", binary);
                break;
            case DIV:
                if (isU32(binary.getAnalysisType())) {
                    emitExprInstruction("xor edx, edx", binary);
                    emitExprInstruction("div ecx", binary);
                } else {
                    emitExprInstruction("cdq", binary);
                    emitExprInstruction("idiv ecx", binary);
                }
                break;
            case MOD:
                if (isU32(binary.getAnalysisType())) {
                    emitExprInstruction("xor edx, edx", binary);
                    emitExprInstruction("div ecx", binary);
                } else {
                    emitExprInstruction("cdq", binary);
                    emitExprInstruction("idiv ecx", binary);
                }
                emitExprInstruction("mov eax, edx", binary);
                break;
            case BIT_AND:
                emitExprInstruction("and eax, ecx", binary);
                break;
            case BIT_OR:
                emitExprInstruction("or eax, ecx", binary);
                break;
            case BIT_XOR:
                emitExprInstruction("xor eax, ecx", binary);
                break;
            case EQ:
            case NE:
            case LT:
            case LE:
            case GT:
            case GE:
                emitComparison(binary, op, leftPointer,
                        isU32(leftType) || isU32(rightType));
                break;
            default:
                throw new IllegalStateException("unhandled binary op: " + op);
        }
    }

    /**
     * Pointer arithmetic scales the numeric operand by the element
     * size; pointer subtraction divides the difference by it.
     */
    private void emitPointerArithmetic(Binary binary, BinaryOp op,
            boolean leftPointer, SyscType leftType, SyscType rightType) {
        boolean bothPointers = leftPointer
                && rightType != null
                && rightType.getKind() == SyscType.Kind.POINTER;
        SyscType pointerType = leftPointer ? leftType : rightType;
        int elementSize = pointerType.getElementType().byteSize();

        emitExpression(binary.getLeft());
        emitExprInstruction("push eax", binary);
        emitExpression(binary.getRight());
        emitExprInstruction("mov ecx, eax", binary);
        emitExprInstruction("pop eax", binary);

        if (bothPointers && op == BinaryOp.SUB) {
            emitExprInstruction("sub eax, ecx", binary);
            emitShift(binary, elementSize, true);
            return;
        }
        if (leftPointer) {
            emitShift(binary, elementSize, false);   // scale ecx (the number)
            emitExprInstruction(op == BinaryOp.ADD ? "add eax, ecx" : "sub eax, ecx",
                    binary);
        } else {
            // numeric + pointer: scale eax (the number), add ecx (the pointer)
            emitShiftForEax(binary, elementSize);
            emitExprInstruction("add eax, ecx", binary);
        }
    }

    private void emitShift(SyscExpression node, int elementSize, boolean divide) {
        if (elementSize == 1) {
            return; // scale 1: nothing to do in either direction
        }
        if (!divide) {
            // multiply path: shl/imul are exact, no change needed
            if (elementSize == 4) {
                emitExprInstruction("shl ecx, 2", node);
            } else if (elementSize == 2) {
                emitExprInstruction("shl ecx, 1", node);
            } else {
                emitExprInstruction("mov edx, " + elementSize, node);
                emitExprInstruction("imul ecx, edx", node);
            }
            return;
        }
        // divide (pointer difference / element size): truncate toward zero
        // like C, using idiv (issue #109). sar would floor toward -inf.
        emitExprInstruction("mov ecx, " + elementSize, node);
        emitExprInstruction("cdq", node);
        emitExprInstruction("idiv ecx", node);
    }

    private void emitShiftForEax(SyscExpression node, int elementSize) {
        if (elementSize == 4) {
            emitExprInstruction("shl eax, 2", node);
        } else if (elementSize == 2) {
            emitExprInstruction("shl eax, 1", node);
        } else if (elementSize != 1) {
            emitExprInstruction("mov edx, " + elementSize, node);
            emitExprInstruction("imul eax, edx", node);
        }
    }

    private void emitComparison(Binary binary, BinaryOp op, boolean pointers,
            boolean unsigned) {
        emitExprInstruction("cmp eax, ecx", binary);
        String done = newLabel();
        emitExprInstruction("mov eax, 0", binary);
        String jump;
        if (op == BinaryOp.EQ) {
            jump = "jne";
        } else if (op == BinaryOp.NE) {
            jump = "je";
        } else if (pointers || unsigned) {
            // Pointer and u32 comparisons are unsigned.
            if (op == BinaryOp.LT) {
                jump = "jae";
            } else if (op == BinaryOp.LE) {
                jump = "ja";
            } else if (op == BinaryOp.GT) {
                jump = "jbe";
            } else {
                jump = "jb";
            }
        } else {
            if (op == BinaryOp.LT) {
                jump = "jge";
            } else if (op == BinaryOp.LE) {
                jump = "jg";
            } else if (op == BinaryOp.GT) {
                jump = "jle";
            } else {
                jump = "jl";
            }
        }
        emitExprInstruction(jump + " " + done, binary);
        emitExprInstruction("mov eax, 1", binary);
        emitExprInstruction(done + ":", binary);
    }

    private void emitLogic(Binary binary, boolean and) {
        emitExpression(binary.getLeft());
        emitExprInstruction("test eax, eax", binary);
        String shortCircuit = newLabel();
        String end = newLabel();
        emitExprInstruction((and ? "jz " : "jnz ") + shortCircuit, binary);
        emitExpression(binary.getRight());
        emitExprInstruction("test eax, eax", binary);
        emitExprInstruction((and ? "jz " : "jnz ") + shortCircuit, binary);
        emitExprInstruction("mov eax, " + (and ? 1 : 0), binary);
        emitExprInstruction("jmp " + end, binary);
        emitExprInstruction(shortCircuit + ":", binary);
        emitExprInstruction("mov eax, " + (and ? 0 : 1), binary);
        emitExprInstruction(end + ":", binary);
    }

    private void emitIndexLoad(Index index) {
        emitLvalueAddress(index);
        SyscType baseType = index.getBase().getAnalysisType();
        SyscType elementType = indexType(baseType);
        if (isChar(elementType)) {
            emitExprInstruction("movzx eax, byte [eax]", index);
        } else {
            emitExprInstruction("mov eax, [eax]", index);
        }
    }

    /** Emits a scalar or pointer struct field load into {@code eax}. */
    private void emitFieldLoad(FieldAccess access) {
        emitLvalueAddress(access);
        SyscType fieldType = access.getAnalysisType();
        if (isChar(fieldType)) {
            emitExprInstruction("movzx eax, byte [eax]", access);
        } else {
            emitExprInstruction("mov eax, [eax]", access);
        }
    }

    /**
     * Emits the address of an index expression into {@code eax}:
     * base pointer plus scaled index.
     */
    private void emitLvalueAddress(SyscExpression target) {
        if (target instanceof Variable) {
            emitAddressVariable((Variable) target);
            return;
        }
        if (target instanceof FieldAccess) {
            FieldAccess access = (FieldAccess) target;
            SyscExpression base = access.getBase();
            if (base instanceof Variable) {
                emitAddressVariable((Variable) base);
            } else if (base instanceof Index) {
                emitLvalueAddress(base);
            } else if (base instanceof Unary
                    && ((Unary) base).getOp() == UnaryOp.DEREF) {
                emitExpression(((Unary) base).getOperand());
            } else {
                throw new IllegalStateException("unsupported struct base " + base);
            }
            SyscType structType = base.getAnalysisType();
            int offset = structType.getStruct().getOffset(access.getFieldName());
            if (offset != 0) {
                emitExprInstruction("add eax, " + offset, target);
            }
            return;
        }
        if (target instanceof Unary
                && ((Unary) target).getOp() == UnaryOp.DEREF) {
            emitExpression(((Unary) target).getOperand());
            return;
        }
        Index index = (Index) target;
        emitExpression(index.getBase());
        emitExprInstruction("push eax", target);
        emitExpression(index.getIndex());
        emitExprInstruction("mov ecx, eax", target);
        emitExprInstruction("pop eax", target);
        SyscType baseType = index.getBase().getAnalysisType();
        int elementSize = indexType(baseType).byteSize();
        emitShift(target, elementSize, false);
        emitExprInstruction("add eax, ecx", target);
    }

    private static SyscType indexType(SyscType baseType) {
        if (baseType.isArray()) {
            return baseType.arrayElement();
        }
        return baseType.getElementType();
    }

    // ------------------------------------------------------------------
    // Data section
    // ------------------------------------------------------------------

    private String emitStringData(String value) {
        String label = newStringLabel();
        StringBuilder bytes = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            if (i > 0) {
                bytes.append(", ");
            }
            bytes.append(value.charAt(i) & 0xFF);
        }
        if (value.length() > 0) {
            bytes.append(", ");
        }
        bytes.append(0);
        dataLines.add(label + ":");
        dataLines.add("    db " + bytes);
        return label;
    }

    private void emitData() {
        boolean hasShared = false;
        boolean hasPrivate = false;
        for (SyscGlobal global : globals.values()) {
            if (global.isShared()) {
                hasShared = true;
            } else {
                hasPrivate = true;
            }
        }
        if (hasShared) {
            out.append("section .shared\n");
            emitGlobals(true);
        }
        if (hasPrivate || !dataLines.isEmpty()) {
            out.append("section .data\n");
            emitGlobals(false);
            // String literals are emitted after all globals. Their byte data
            // therefore cannot change the offsets of subsequent globals.
            for (String line : dataLines) {
                out.append(line).append('\n');
            }
        }
    }

    private void emitGlobals(boolean shared) {
        int dataOffset = 0;
        for (SyscGlobal global : globals.values()) {
            if (global.isShared() != shared) {
                continue;
            }
            int alignment = globalAlignment(global.getType());
            int padding = (alignment - dataOffset % alignment) % alignment;
            if (padding > 0) {
                emitZeroData(padding);
                dataOffset += padding;
            }
            emitGlobal(global);
            dataOffset += globalSize(global.getType());
        }
    }

    private static int globalAlignment(SyscType type) {
        if (type.isArray()) {
            return globalAlignment(type.arrayElement());
        }
        if (type.getKind() == SyscType.Kind.STRUCT) {
            return type.getStruct().alignment();
        }
        return type.byteSize();
    }

    private static int globalSize(SyscType type) {
        if (type.isArray()) {
            return type.getArraySize() * type.arrayElement().byteSize();
        }
        return type.byteSize();
    }

    private void emitGlobal(SyscGlobal global) {
        SyscType type = global.getType();
        if (type.getKind() == SyscType.Kind.STRUCT
                || (type.isArray()
                        && type.arrayElement().getKind() == SyscType.Kind.STRUCT)) {
            if (global.getInitializer() != null) {
                throw new IllegalStateException("whole-struct global initializer");
            }
            int bytes = type.isArray()
                    ? type.getArraySize() * type.arrayElement().byteSize()
                    : type.byteSize();
            out.append(global.getName()).append(":\n");
            emitZeroData(bytes);
            return;
        }
        if (type.isArray()) {
            if (global.getInitializer() != null) {
                throw new IllegalStateException("array global initializer");
            }
            SyscType element = type.arrayElement();
            String directive = isChar(element) ? "db" : "dd";
            StringBuilder zeros = new StringBuilder();
            for (int i = 0; i < type.getArraySize(); i++) {
                if (i > 0) {
                    zeros.append(", ");
                }
                zeros.append(0);
            }
            out.append(global.getName()).append(":\n");
            out.append("    ").append(directive).append(' ').append(zeros)
                    .append('\n');
            return;
        }
        out.append(global.getName()).append(":\n");
        SyscExpression initializer = global.getInitializer();
        if (initializer == null) {
            out.append("    ").append(isChar(type) ? "db" : "dd").append(" 0\n");
            return;
        }
        if (initializer instanceof NumberLiteral) {
            out.append("    ").append(isChar(type) ? "db" : "dd").append(' ')
                    .append(formatConstant(((NumberLiteral) initializer).getValue()))
                    .append('\n');
        } else if (initializer instanceof CharLiteral) {
            out.append("    db ").append(((CharLiteral) initializer).getValue() & 0xFF)
                    .append('\n');
        } else if (initializer instanceof Unary) {
            Unary unary = (Unary) initializer;
            long value = -((NumberLiteral) unary.getOperand()).getValue();
            out.append("    ").append(isChar(type) ? "db" : "dd").append(' ')
                    .append(formatConstant(value & 0xFFFFFFFFL)).append('\n');
        } else if (initializer instanceof StringLiteral) {
            String label = emitStringData(((StringLiteral) initializer).getValue());
            out.append("    dd ").append(label).append('\n');
        } else {
            throw new IllegalStateException("non-constant global initializer");
        }
    }

    /** Emits exactly {@code bytes} zero bytes, including struct tail padding. */
    private void emitZeroData(int bytes) {
        int fullWords = bytes / 4;
        int remainingBytes = bytes % 4;
        if (fullWords > 0) {
            StringBuilder zeros = new StringBuilder();
            for (int i = 0; i < fullWords; i++) {
                if (i > 0) {
                    zeros.append(", ");
                }
                zeros.append('0');
            }
            out.append("    dd ").append(zeros).append('\n');
        }
        if (remainingBytes > 0) {
            StringBuilder zeros = new StringBuilder();
            for (int i = 0; i < remainingBytes; i++) {
                if (i > 0) {
                    zeros.append(", ");
                }
                zeros.append('0');
            }
            out.append("    db ").append(zeros).append('\n');
        }
    }

    /** Formats a 32-bit constant: decimal when small, hex otherwise. */
    private static String formatConstant(long value) {
        long unsigned = value & 0xFFFFFFFFL;
        if (unsigned <= 0x7FFFFFFFL) {
            return Long.toString(unsigned);
        }
        return "0x" + Long.toString(unsigned, 16).toUpperCase();
    }
}