/*
 This file is part of YaBS.

 YaBS is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 YaBS is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.openyabs.pruefung.engine;

import java.util.List;

/**
 * AST node types for the restricted, safe rule-package formula language
 * (recursive descent, zero {@code eval}/script engines).
 */
public sealed interface FormulaAst permits
        FormulaAst.NumberLiteral,
        FormulaAst.TextLiteral,
        FormulaAst.BoolLiteral,
        FormulaAst.VarRef,
        FormulaAst.UnaryOp,
        FormulaAst.BinaryOp,
        FormulaAst.InListOp,
        FormulaAst.FuncCall {

    enum ValueType {
        ZAHL, BOOL, TEXT, UNBEKANNT
    }

    record NumberLiteral(double value) implements FormulaAst {
    }

    record TextLiteral(String value) implements FormulaAst {
    }

    record BoolLiteral(boolean value) implements FormulaAst {
    }

    record VarRef(String name) implements FormulaAst {
    }

    record UnaryOp(String op, FormulaAst operand) implements FormulaAst {
    }

    record BinaryOp(String op, FormulaAst left, FormulaAst right) implements FormulaAst {
    }

    record InListOp(FormulaAst target, List<Object> literals) implements FormulaAst {
    }

    record FuncCall(String name, List<FormulaAst> args) implements FormulaAst {
    }
}
