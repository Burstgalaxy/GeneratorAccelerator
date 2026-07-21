package dev.sixik.generator_accelerator.common.density.compiler.compiler;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.stmt.*;
import gpu_ir.Ir;

public class Al2gCompiler {

    public static byte[] compileJavaToProtobuf(String javaSource) {
        CompilationUnit cu = StaticJavaParser.parse(javaSource);
        MethodDeclaration method = cu.findFirst(MethodDeclaration.class)
                .orElseThrow(() -> new RuntimeException("No method found"));

        Ir.Program.Builder programBuilder = Ir.Program.newBuilder();
        Ir.Kernel.Builder kernelBuilder = Ir.Kernel.newBuilder();

        kernelBuilder.setName(method.getNameAsString());

        for (Parameter param : method.getParameters()) {
            Ir.Variable.Builder varBuilder = Ir.Variable.newBuilder();
            varBuilder.setName(param.getNameAsString());
            varBuilder.setType(mapJavaTypeToProto(param.getType().asString()));
            kernelBuilder.addArgs(varBuilder.build());
        }

        BlockStmt body = method.getBody()
                .orElseThrow(() -> new RuntimeException("Method has no body"));
        kernelBuilder.setBody(translateBlockStatement(body));

        programBuilder.addKernels(kernelBuilder.build());
        return programBuilder.build().toByteArray();
    }

    private static Ir.DataType mapJavaTypeToProto(String typeName) {
        switch (typeName.toLowerCase()) {
            case "float":
                return Ir.DataType.FLOAT;
            case "int":
                return Ir.DataType.INT;
            case "float[]":
                return Ir.DataType.FLOAT_PTR;
            case "int[]":
                return Ir.DataType.INT_PTR;
            default:
                return Ir.DataType.FLOAT;
        }
    }

    private static Ir.Statement translateBlockStatement(BlockStmt block) {
        Ir.Block.Builder blockBuilder = Ir.Block.newBuilder();
        for (com.github.javaparser.ast.stmt.Statement stmt : block.getStatements()) {
            blockBuilder.addStatements(translateStatement(stmt));
        }
        return Ir.Statement.newBuilder().setBlock(blockBuilder.build()).build();
    }

    private static Ir.Statement translateStatement(com.github.javaparser.ast.stmt.Statement jStmt) {
        Ir.Statement.Builder stmtBuilder = Ir.Statement.newBuilder();

        if (jStmt.isExpressionStmt()) {
            com.github.javaparser.ast.expr.Expression expr = jStmt.asExpressionStmt().getExpression();
            if (expr.isVariableDeclarationExpr()) {
                VariableDeclarationExpr dec = expr.asVariableDeclarationExpr();
                var varDeclarator = dec.getVariable(0);
                Ir.VarDeclaration.Builder declBuilder = Ir.VarDeclaration.newBuilder();
                Ir.Variable.Builder varBuilder = Ir.Variable.newBuilder();
                varBuilder.setName(varDeclarator.getNameAsString());
                varBuilder.setType(mapJavaTypeToProto(dec.getCommonType().asString()));
                declBuilder.setVar(varBuilder.build());
                if (varDeclarator.getInitializer().isPresent()) {
                    declBuilder.setInitValue(translateExpression(varDeclarator.getInitializer().get()));
                }
                stmtBuilder.setDecl(declBuilder.build());
            } else if (expr.isAssignExpr()) {
                AssignExpr assign = expr.asAssignExpr();
                Ir.Assignment.Builder assignBuilder = Ir.Assignment.newBuilder();
                com.github.javaparser.ast.expr.Expression target = assign.getTarget();
                if (target.isArrayAccessExpr()) {
                    ArrayAccessExpr arrAcc = target.asArrayAccessExpr();
                    Ir.ArrayAccess.Builder arrBuilder = Ir.ArrayAccess.newBuilder();
                    arrBuilder.setArrayName(arrAcc.getName().toString());
                    arrBuilder.setIndex(translateExpression(arrAcc.getIndex()));
                    assignBuilder.setTargetArray(arrBuilder.build());
                } else {
                    assignBuilder.setTargetVar(target.toString());
                }
                assignBuilder.setValue(translateExpression(assign.getValue()));
                stmtBuilder.setAssign(assignBuilder.build());
            }
        } else if (jStmt.isForStmt()) {
            ForStmt forStmt = jStmt.asForStmt();
            Ir.ForLoop.Builder forBuilder = Ir.ForLoop.newBuilder();
            if (!forStmt.getInitialization().isEmpty() && forStmt.getInitialization().get(0).isVariableDeclarationExpr()) {
                var varDec = forStmt.getInitialization().get(0).asVariableDeclarationExpr();
                forBuilder.setLoopVar(varDec.getVariable(0).getNameAsString());
                if (varDec.getVariable(0).getInitializer().isPresent()) {
                    forBuilder.setStart(translateExpression(varDec.getVariable(0).getInitializer().get()));
                }
            }
            if (forStmt.getCompare().isPresent()) {
                com.github.javaparser.ast.expr.Expression cmp = forStmt.getCompare().get();
                if (cmp.isBinaryExpr()) {
                    forBuilder.setEnd(translateExpression(cmp.asBinaryExpr().getRight()));
                }
            }
            forBuilder.setBody(translateStatement(forStmt.getBody()));
            stmtBuilder.setForLoop(forBuilder.build());
        } else if (jStmt.isBlockStmt()) {
            return translateBlockStatement(jStmt.asBlockStmt());
        } else if (jStmt.isIfStmt()) {
            IfStmt ifStmt = jStmt.asIfStmt();
            Ir.IfStatement.Builder ifBuilder = Ir.IfStatement.newBuilder();
            ifBuilder.setCondition(translateExpression(ifStmt.getCondition()));
            ifBuilder.setThenBranch(translateStatement(ifStmt.getThenStmt()));
            if (ifStmt.getElseStmt().isPresent()) {
                ifBuilder.setElseBranch(translateStatement(ifStmt.getElseStmt().get()));
            }
            stmtBuilder.setIfStmt(ifBuilder.build());
        } else if (jStmt.isWhileStmt()) {
            WhileStmt wStmt = jStmt.asWhileStmt();
            Ir.WhileLoop.Builder wBuilder = Ir.WhileLoop.newBuilder();
            wBuilder.setCondition(translateExpression(wStmt.getCondition()));
            wBuilder.setBody(translateStatement(wStmt.getBody()));
            stmtBuilder.setWhileLoop(wBuilder.build());
        } else if (jStmt.isDoStmt()) {
            DoStmt dStmt = jStmt.asDoStmt();
            Ir.DoWhileLoop.Builder dBuilder = Ir.DoWhileLoop.newBuilder();
            dBuilder.setCondition(translateExpression(dStmt.getCondition()));
            dBuilder.setBody(translateStatement(dStmt.getBody()));
            stmtBuilder.setDoWhileLoop(dBuilder.build());
        } else if (jStmt.isReturnStmt()) {
            ReturnStmt rStmt = jStmt.asReturnStmt();
            Ir.ReturnStmt.Builder rBuilder = Ir.ReturnStmt.newBuilder();
            if (rStmt.getExpression().isPresent()) {
                rBuilder.setValue(translateExpression(rStmt.getExpression().get()));
                rBuilder.setHasValue(true);
            } else {
                rBuilder.setHasValue(false);
            }
            stmtBuilder.setReturnStmt(rBuilder.build());
        } else if (jStmt.isBreakStmt()) {
            stmtBuilder.setBreakStmt(Ir.BreakStmt.newBuilder().build());
        } else if (jStmt.isContinueStmt()) {
            stmtBuilder.setContinueStmt(Ir.ContinueStmt.newBuilder().build());
        }

        return stmtBuilder.build();
    }

    private static Ir.Expression translateExpression(com.github.javaparser.ast.expr.Expression jExpr) {
        Ir.Expression.Builder exprBuilder = Ir.Expression.newBuilder();

        if (jExpr.isIntegerLiteralExpr()) {
            exprBuilder.setLiteralInt(jExpr.asIntegerLiteralExpr().asInt());
        } else if (jExpr.isDoubleLiteralExpr()) {
            exprBuilder.setLiteralFloat((float) jExpr.asDoubleLiteralExpr().asDouble());
        } else if (jExpr.isBooleanLiteralExpr()) {
            exprBuilder.setLiteralInt(jExpr.asBooleanLiteralExpr().getValue() ? 1 : 0);
        } else if (jExpr.isNameExpr()) {
            exprBuilder.setVarRef(jExpr.asNameExpr().getNameAsString());
        } else if (jExpr.isArrayAccessExpr()) {
            ArrayAccessExpr arrAcc = jExpr.asArrayAccessExpr();
            Ir.ArrayAccess.Builder arrBuilder = Ir.ArrayAccess.newBuilder();
            arrBuilder.setArrayName(arrAcc.getName().toString());
            arrBuilder.setIndex(translateExpression(arrAcc.getIndex()));
            exprBuilder.setArrayAccess(arrBuilder.build());
        } else if (jExpr.isBinaryExpr()) {
            BinaryExpr bin = jExpr.asBinaryExpr();
            Ir.BinaryOp.Builder binBuilder = Ir.BinaryOp.newBuilder();
            switch (bin.getOperator()) {
                case PLUS:
                    binBuilder.setOp(Ir.OpType.ADD);
                    break;
                case MINUS:
                    binBuilder.setOp(Ir.OpType.SUB);
                    break;
                case MULTIPLY:
                    binBuilder.setOp(Ir.OpType.MUL);
                    break;
                case DIVIDE:
                    binBuilder.setOp(Ir.OpType.DIV);
                    break;
                case REMAINDER:
                    binBuilder.setOp(Ir.OpType.MOD);
                    break;
                case GREATER:
                    binBuilder.setOp(Ir.OpType.GT);
                    break;
                case LESS:
                    binBuilder.setOp(Ir.OpType.LT);
                    break;
                case GREATER_EQUALS:
                    binBuilder.setOp(Ir.OpType.GE);
                    break;
                case LESS_EQUALS:
                    binBuilder.setOp(Ir.OpType.LE);
                    break;
                case EQUALS:
                    binBuilder.setOp(Ir.OpType.EQ);
                    break;
                case NOT_EQUALS:
                    binBuilder.setOp(Ir.OpType.NEQ);
                    break;
                case BINARY_AND:
                    binBuilder.setOp(Ir.OpType.BIT_AND);
                    break;
                case BINARY_OR:
                    binBuilder.setOp(Ir.OpType.BIT_OR);
                    break;
                case XOR:
                    binBuilder.setOp(Ir.OpType.BIT_XOR);
                    break;
                case LEFT_SHIFT:
                    binBuilder.setOp(Ir.OpType.SHL);
                    break;
                case SIGNED_RIGHT_SHIFT:
                case UNSIGNED_RIGHT_SHIFT:
                    binBuilder.setOp(Ir.OpType.SHR);
                    break;
                case AND:
                    binBuilder.setOp(Ir.OpType.LOGICAL_AND);
                    break;
                case OR:
                    binBuilder.setOp(Ir.OpType.LOGICAL_OR);
                    break;
                default:
                    binBuilder.setOp(Ir.OpType.ADD);
            }
            binBuilder.setLeft(translateExpression(bin.getLeft()));
            binBuilder.setRight(translateExpression(bin.getRight()));
            exprBuilder.setBinaryOp(binBuilder.build());
        } else if (jExpr.isUnaryExpr()) {
            UnaryExpr un = jExpr.asUnaryExpr();
            Ir.UnaryOp.Builder unBuilder = Ir.UnaryOp.newBuilder();
            switch (un.getOperator()) {
                case MINUS:
                    unBuilder.setOperator("-");
                    break;
                case LOGICAL_COMPLEMENT:
                    unBuilder.setOperator("!");
                    break;
                case BITWISE_COMPLEMENT:
                    unBuilder.setOperator("~");
                    break;
                default:
                    unBuilder.setOperator("");
            }
            unBuilder.setOperand(translateExpression(un.getExpression()));
            exprBuilder.setUnaryOp(unBuilder.build());
        } else if (jExpr.isMethodCallExpr()) {
            MethodCallExpr call = jExpr.asMethodCallExpr();
            String methodName = call.getNameAsString();


            Ir.IntrinsicCall.Builder callBuilder = Ir.IntrinsicCall.newBuilder();
            if (call.getScope().isPresent() && call.getScope().get().toString().equals("Math")) {
                callBuilder.setName("Math." + methodName);
            } else {
                callBuilder.setName(methodName);
            }
            for (com.github.javaparser.ast.expr.Expression arg : call.getArguments()) {
                callBuilder.addArguments(translateExpression(arg));
            }
            exprBuilder.setIntrinsicCall(callBuilder.build());
        } else if (jExpr.isEnclosedExpr()) {
            return translateExpression(jExpr.asEnclosedExpr().getInner());
        }

        return exprBuilder.build();
    }
}