package org.telegram.utils.lotus.plugins;

import androidx.annotation.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight, zero-native-bloat Python 3 -> Rhino-compatible JS compiler + Python stdlib &
 * exteraGram-compatible BasePlugin / ui.settings shim running inside LotusGram's Rhino sandbox.
 *
 * Emits 100% Rhino-1.7.14-safe JS (prototype-based classes, indexed loops, default-arg guards)
 * while supporting modern Python 3 syntax: indentation blocks, classes, def, f-strings,
 * triple quotes, raw strings, True/False/None, and/or/not, in/not in, is/is not, //, **,
 * slices ([::-1], [a:b:c]), negative indexing, list comprehensions, ternary expressions,
 * keyword arguments (Header/Switch/Input/Selector/HookResult), and both Lotus function-style
 * AND exteraGram BasePlugin class-style plugins.
 */
public final class LotusPythonTranspiler {

    private static final Pattern DEF_PATTERN = Pattern.compile("^def\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\((.*)\\)\\s*(?:->[^:]+)?\\s*:$");
    private static final Pattern CLASS_PATTERN = Pattern.compile("^class\\s+([A-Za-z_][A-Za-z0-9_]*)(?:\\s*\\(([^)]*)\\))?\\s*:$");
    private static final Pattern FOR_PATTERN = Pattern.compile("^for\\s+([A-Za-z_][A-Za-z0-9_]*(?:\\s*,\\s*[A-Za-z_][A-Za-z0-9_]*)*)\\s+in\\s+(.+):$");
    private static final Pattern EXCEPT_PATTERN = Pattern.compile("^except(?:\\s+([A-Za-z0-9_.,\\s()]+?))?(?:\\s+as\\s+([A-Za-z_][A-Za-z0-9_]*))?\\s*:$");
    private static final Pattern SIMPLE_ASSIGN_PATTERN = Pattern.compile("^([A-Za-z_][A-Za-z0-9_]*)(?:\\s*:\\s*[A-Za-z0-9_\\[\\],\\s|.]+)?\\s*=([^=].*)$");
    private static final Pattern AUG_ASSIGN_PATTERN = Pattern.compile("^(.+?)\\s*(\\+=|-=|\\*=|/=|%=)\\s*(.+)$");

    private static final class LogicalLine {
        final int indent;
        final String text;
        final int lineNumber;

        LogicalLine(int indent, String text, int lineNumber) {
            this.indent = indent;
            this.text = text;
            this.lineNumber = lineNumber;
        }
    }

    private static final class BlockFrame {
        final int indent;
        final String className; // non-null if class body (no enclosing `{}`)
        final boolean isFunction;
        final boolean closeWithSemicolon;
        final Set<String> declaredVars = new HashSet<>();

        BlockFrame(int indent, String className, boolean isFunction, boolean closeWithSemicolon) {
            this.indent = indent;
            this.className = className;
            this.isFunction = isFunction;
            this.closeWithSemicolon = closeWithSemicolon;
        }

        boolean isClass() {
            return className != null;
        }
    }

    private LotusPythonTranspiler() {
    }

    @NonNull
    public static String transpile(@NonNull String pythonSource) {
        return transpile(pythonSource, new java.util.TreeMap<>());
    }

    static String transpile(String pythonSource, java.util.TreeMap<Integer, Integer> sourceLines) {
        sourceLines.clear();
        int scanned = 0, generatedLine = 1;
        if (!pythonSource.isEmpty() && pythonSource.charAt(0) == '\uFEFF') {
            pythonSource = pythonSource.substring(1);
        }
        List<LogicalLine> lines = splitLogicalLines(pythonSource);
        StringBuilder out = new StringBuilder(pythonSource.length() * 2 + 4096);
        out.append(PYTHON_RUNTIME_PRELUDE).append('\n');

        Deque<BlockFrame> stack = new ArrayDeque<>();
        BlockFrame rootFrame = new BlockFrame(-1, null, false, false);
        stack.push(rootFrame);

        String detectedPluginClass = null;
        Set<String> topLevelFuncs = new HashSet<>();
        int loopCounter = 0;

        for (int i = 0; i < lines.size(); i++) {
            LogicalLine line = lines.get(i);
            String trimmed = line.text.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("@")) {
                continue;
            }

            // Close all blocks strictly deeper than this line's indent
            while (stack.size() > 1 && line.indent < stack.peek().indent) {
                closeFrame(stack.pop(), out);
            }
            // Close sibling block at the same indent unless continuing an if/try chain
            if (stack.size() > 1 && line.indent == stack.peek().indent) {
                boolean isContinuation = trimmed.startsWith("elif ")
                        || trimmed.equals("else:")
                        || trimmed.startsWith("except")
                        || trimmed.equals("finally:");
                if (!isContinuation) {
                    closeFrame(stack.pop(), out);
                }
            }

            while (scanned < out.length()) {
                if (out.charAt(scanned++) == '\n') generatedLine++;
            }
            sourceLines.put(generatedLine, line.lineNumber);
            BlockFrame current = stack.peek();

            if (trimmed.matches("(?:from|import)\\s+(?:android|java|javax|jnius)(?:[.\\s].*)?")
                    || trimmed.matches("(?:from|import)\\s+.*\\bfind_class\\b.*")) {
                throw new IllegalArgumentException("Python line " + line.lineNumber +
                        ": Java imports and find_class are blocked. Use lotus.getDeviceInfo() with @permissions device_info.");
            }
            if (trimmed.matches("from\\s+(?:base_plugin|client_utils|android_utils|ui\\.settings|ui\\.bulletin)\\s+import\\s+.*")) {
                String imported = trimmed.substring(trimmed.indexOf("import") + 6).replace("(", "").replace(")", "");
                for (String item : imported.split(",")) {
                    String[] alias = item.trim().split("\\s+as\\s+");
                    if (alias.length == 2 && alias[0].matches("[a-zA-Z_]\\w*") && alias[1].matches("[a-zA-Z_]\\w*")) {
                        out.append("var ").append(alias[1]).append(" = ").append(alias[0]).append(";\n");
                    }
                }
                continue;
            }
            if (trimmed.equals("super().__init__()")) continue; // Parent constructor already emitted.
            // Skip Python import statements (stdlib & shims are preloaded)
            if (trimmed.startsWith("import ") || trimmed.startsWith("from ")) {
                continue;
            }

            // Class definition -> Rhino-safe prototype class
            Matcher cm = CLASS_PATTERN.matcher(trimmed);
            if (cm.matches()) {
                String clsName = cm.group(1);
                String base = cm.group(2) != null ? cm.group(2).trim() : "";
                if (base.contains(",")) {
                    base = base.substring(0, base.indexOf(',')).trim();
                }
                boolean extendsBasePlugin = "BasePlugin".equals(base) || base.endsWith(".BasePlugin");
                if (extendsBasePlugin) {
                    detectedPluginClass = clsName;
                    base = "BasePlugin";
                }
                out.append("function ").append(clsName).append("() {\n");
                out.append("  if (!(this instanceof ").append(clsName).append(")) {\n");
                out.append("    var __py_inst = Object.create(").append(clsName).append(".prototype);\n");
                out.append("    ").append(clsName).append(".apply(__py_inst, arguments);\n");
                out.append("    return __py_inst;\n");
                out.append("  }\n");
                if (!base.isEmpty() && !"object".equals(base)) {
                    out.append("  ").append(base).append(".call(this);\n");
                }
                out.append("  if (typeof this.__py_init === 'function') this.__py_init.apply(this, arguments);\n");
                out.append("}\n");
                if (!base.isEmpty() && !"object".equals(base)) {
                    out.append(clsName).append(".prototype = Object.create(").append(base).append(".prototype);\n");
                    out.append(clsName).append(".prototype.constructor = ").append(clsName).append(";\n");
                }
                stack.push(new BlockFrame(line.indent, clsName, false, false));
                continue;
            }

            // Function / method definition (strip optional async prefix)
            if (trimmed.startsWith("async def ")) {
                trimmed = trimmed.substring(6);
            }
            Matcher dm = DEF_PATTERN.matcher(trimmed);
            if (dm.matches()) {
                String fnName = dm.group(1);
                String rawParams = dm.group(2).trim();
                boolean inClass = current != null && current.isClass();
                List<String> paramNames = new ArrayList<>();
                List<String> defaultGuards = new ArrayList<>();
                parseParams(rawParams, inClass, paramNames, defaultGuards);
                String jsParamList = joinStrings(paramNames, ", ");

                if (inClass) {
                    String methodName = "__init__".equals(fnName) ? "__py_init" : fnName;
                    out.append(current.className).append(".prototype.").append(methodName)
                            .append(" = function(").append(jsParamList).append(") {\n");
                    out.append("  var self = this;\n");
                } else {
                    if (stack.size() == 1) {
                        topLevelFuncs.add(fnName);
                    }
                    out.append("function ").append(fnName).append("(").append(jsParamList).append(") {\n");
                }
                for (int g = 0; g < defaultGuards.size(); g++) {
                    out.append("  ").append(defaultGuards.get(g)).append('\n');
                }
                BlockFrame fnFrame = new BlockFrame(line.indent, null, true, inClass);
                fnFrame.declaredVars.addAll(paramNames);
                if (inClass) fnFrame.declaredVars.add("self");
                stack.push(fnFrame);
                continue;
            }

            // Control flow headers
            if (trimmed.startsWith("if ") && trimmed.endsWith(":")) {
                String cond = trimmed.substring(3, trimmed.length() - 1).trim();
                out.append("if (").append(translateExpr(cond)).append(") {\n");
                stack.push(new BlockFrame(line.indent, null, current != null && current.isFunction, false));
                continue;
            }
            if (trimmed.startsWith("elif ") && trimmed.endsWith(":")) {
                if (stack.size() > 1) stack.pop();
                String cond = trimmed.substring(5, trimmed.length() - 1).trim();
                out.append("} else if (").append(translateExpr(cond)).append(") {\n");
                stack.push(new BlockFrame(line.indent, null, current != null && current.isFunction, false));
                continue;
            }
            if (trimmed.equals("else:")) {
                if (stack.size() > 1) stack.pop();
                out.append("} else {\n");
                stack.push(new BlockFrame(line.indent, null, current != null && current.isFunction, false));
                continue;
            }
            if (trimmed.startsWith("while ") && trimmed.endsWith(":")) {
                String cond = trimmed.substring(6, trimmed.length() - 1).trim();
                out.append("while (").append(translateExpr(cond)).append(") {\n");
                stack.push(new BlockFrame(line.indent, null, current != null && current.isFunction, false));
                continue;
            }
            Matcher fm = FOR_PATTERN.matcher(trimmed);
            if (fm.matches()) {
                String varsRaw = fm.group(1).trim();
                String iter = fm.group(2).trim();
                int lid = ++loopCounter;
                String arrVar = "__py_arr_" + lid;
                String idxVar = "__py_idx_" + lid;
                out.append("var ").append(arrVar).append(" = __py_iter(").append(translateExpr(iter)).append(");\n");
                out.append("for (var ").append(idxVar).append(" = 0; ").append(idxVar).append(" < ")
                        .append(arrVar).append(".length; ").append(idxVar).append("++) {\n");
                BlockFrame loopFrame = new BlockFrame(line.indent, null, current != null && current.isFunction, false);
                String[] varParts = varsRaw.split(",");
                if (varParts.length == 1) {
                    String v = varParts[0].trim();
                    out.append("  var ").append(v).append(" = ").append(arrVar).append("[").append(idxVar).append("];\n");
                    loopFrame.declaredVars.add(v);
                } else {
                    String itemVar = "__py_item_" + lid;
                    out.append("  var ").append(itemVar).append(" = ").append(arrVar).append("[").append(idxVar).append("];\n");
                    for (int vi = 0; vi < varParts.length; vi++) {
                        String v = varParts[vi].trim();
                        out.append("  var ").append(v).append(" = ").append(itemVar).append("[").append(vi).append("];\n");
                        loopFrame.declaredVars.add(v);
                    }
                }
                stack.push(loopFrame);
                continue;
            }
            if (trimmed.equals("try:")) {
                out.append("try {\n");
                stack.push(new BlockFrame(line.indent, null, current != null && current.isFunction, false));
                continue;
            }
            Matcher em = EXCEPT_PATTERN.matcher(trimmed);
            if (em.matches()) {
                if (stack.size() > 1) stack.pop();
                String errVar = em.group(2) != null ? em.group(2).trim() : "__py_err";
                out.append("} catch (").append(errVar).append(") {\n");
                BlockFrame catchFrame = new BlockFrame(line.indent, null, current != null && current.isFunction, false);
                catchFrame.declaredVars.add(errVar);
                stack.push(catchFrame);
                continue;
            }
            if (trimmed.equals("finally:")) {
                if (stack.size() > 1) stack.pop();
                out.append("} finally {\n");
                stack.push(new BlockFrame(line.indent, null, current != null && current.isFunction, false));
                continue;
            }
            if (trimmed.startsWith("with ") && trimmed.endsWith(":")) {
                String body = trimmed.substring(5, trimmed.length() - 1).trim();
                int asPos = findTopLevelKeyword(body, "as");
                if (asPos > 0) {
                    String exprPart = body.substring(0, asPos).trim();
                    String varPart = body.substring(asPos + 2).trim();
                    out.append("{ var ").append(varPart).append(" = ").append(translateExpr(exprPart)).append(";\n");
                    BlockFrame wf = new BlockFrame(line.indent, null, current != null && current.isFunction, false);
                    wf.declaredVars.add(varPart);
                    stack.push(wf);
                } else {
                    out.append("{ ").append(translateExpr(body)).append(";\n");
                    stack.push(new BlockFrame(line.indent, null, current != null && current.isFunction, false));
                }
                continue;
            }

            // Simple statements
            if (trimmed.equals("pass") || trimmed.equals("...") || trimmed.startsWith("super().__init__(")) {
                out.append(";\n");
                continue;
            }
            if (trimmed.startsWith("del ")) {
                out.append("delete ").append(translateExpr(trimmed.substring(4).trim())).append(";\n");
                continue;
            }
            if (trimmed.startsWith("assert ")) {
                String rest = trimmed.substring(7).trim();
                List<String> parts = splitTopLevel(rest, ',');
                String cond = parts.isEmpty() ? "true" : parts.get(0).trim();
                out.append("if (!(").append(translateExpr(cond)).append(")) throw new Error('AssertionError');\n");
                continue;
            }
            if (trimmed.equals("break") || trimmed.equals("continue")) {
                out.append(trimmed).append(";\n");
                continue;
            }
            if (trimmed.equals("return")) {
                out.append("return;\n");
                continue;
            }
            if (trimmed.startsWith("return ")) {
                out.append("return ").append(translateExpr(trimmed.substring(7).trim())).append(";\n");
                continue;
            }
            if (trimmed.startsWith("raise ")) {
                out.append("throw ").append(translateExpr(trimmed.substring(6).trim())).append(";\n");
                continue;
            }
            if (trimmed.startsWith("global ") || trimmed.startsWith("nonlocal ")) {
                continue;
            }

            // Augmented assignment
            Matcher am = AUG_ASSIGN_PATTERN.matcher(trimmed);
            if (am.matches() && !trimmed.contains("==")) {
                String lhs = am.group(1).trim();
                String op = am.group(2);
                String rhs = am.group(3).trim();
                out.append(translateExpr(lhs)).append(" ").append(op).append(" ").append(translateExpr(rhs)).append(";\n");
                continue;
            }

            // Class field assignment: `KEY = val` inside class body -> `ClassName.prototype.KEY = val;`
            Matcher sm = SIMPLE_ASSIGN_PATTERN.matcher(trimmed);
            if (sm.matches()) {
                String varName = sm.group(1);
                String rhs = sm.group(2).trim();
                if (current != null && current.isClass()) {
                    out.append(current.className).append(".prototype.").append(varName)
                            .append(" = ").append(translateExpr(rhs)).append(";\n");
                } else if (!isVarDeclared(stack, varName)) {
                    if (current != null) current.declaredVars.add(varName);
                    out.append("var ").append(varName).append(" = ").append(translateExpr(rhs)).append(";\n");
                } else {
                    out.append(varName).append(" = ").append(translateExpr(rhs)).append(";\n");
                }
                continue;
            }

            // Attribute/index assignment, tuple unpacking, or general expression
            int eqIdx = findTopLevelAssignIndex(trimmed);
            if (eqIdx > 0) {
                String lhs = trimmed.substring(0, eqIdx).trim();
                String rhs = trimmed.substring(eqIdx + 1).trim();
                if (lhs.contains(",") && !lhs.contains("[") && !lhs.contains("(")) {
                    String tmp = "__py_tup_" + (++loopCounter);
                    out.append("var ").append(tmp).append(" = ").append(translateExpr(rhs)).append(";\n");
                    String[] vars = lhs.split(",");
                    for (int vi = 0; vi < vars.length; vi++) {
                        String v = vars[vi].trim();
                        if (!isVarDeclared(stack, v)) {
                            if (current != null) current.declaredVars.add(v);
                            out.append("var ");
                        }
                        out.append(v).append(" = ").append(tmp).append("[").append(vi).append("];\n");
                    }
                } else {
                    out.append(translateExpr(lhs)).append(" = ").append(translateExpr(rhs)).append(";\n");
                }
            } else {
                out.append(translateExpr(trimmed)).append(";\n");
            }
        }

        while (stack.size() > 1) {
            closeFrame(stack.pop(), out);
        }

        // Auto-wire BasePlugin subclass or top-level functions into registerPlugin(...)
        out.append('\n');
        if (detectedPluginClass != null) {
            out.append("__py_register_class(new ").append(detectedPluginClass).append("());\n");
        } else {
            out.append("__py_register_functions({\n");
            if (topLevelFuncs.contains("on_load")) out.append("  on_load: on_load,\n");
            if (topLevelFuncs.contains("on_plugin_load")) out.append("  on_load: on_plugin_load,\n");
            if (topLevelFuncs.contains("on_unload")) out.append("  on_unload: on_unload,\n");
            if (topLevelFuncs.contains("on_plugin_unload")) out.append("  on_unload: on_plugin_unload,\n");
            if (topLevelFuncs.contains("settings")) out.append("  settings: settings,\n");
            if (topLevelFuncs.contains("create_settings")) out.append("  settings: create_settings,\n");
            if (topLevelFuncs.contains("on_command")) out.append("  on_command: on_command,\n");
            if (topLevelFuncs.contains("on_send_message")) out.append("  on_send_message: on_send_message,\n");
            if (topLevelFuncs.contains("on_send_message_hook")) out.append("  on_send_message_hook: on_send_message_hook,\n");
            if (topLevelFuncs.contains("on_receive_message")) out.append("  on_receive_message: on_receive_message,\n");
            if (topLevelFuncs.contains("on_message_menu")) out.append("  on_message_menu: on_message_menu,\n");
            if (topLevelFuncs.contains("on_message_menu_click")) out.append("  on_message_menu_click: on_message_menu_click,\n");
            if (topLevelFuncs.contains("on_settings_action")) out.append("  on_settings_action: on_settings_action,\n");
            for (String fn : topLevelFuncs) {
                if (!fn.startsWith("__") && !fn.equals("on_load") && !fn.equals("on_unload")
                        && !fn.equals("settings") && !fn.equals("create_settings")
                        && !fn.equals("on_command") && !fn.equals("on_send_message")
                        && !fn.equals("on_send_message_hook") && !fn.equals("on_receive_message")
                        && !fn.equals("on_message_menu") && !fn.equals("on_message_menu_click")
                        && !fn.equals("on_settings_action") && !fn.equals("on_plugin_load")
                        && !fn.equals("on_plugin_unload")) {
                    out.append("  ").append(fn).append(": ").append(fn).append(",\n");
                }
            }
            out.append("});\n");
        }
        return out.toString();
    }

    private static void closeFrame(BlockFrame frame, StringBuilder out) {
        if (frame.isClass()) {
            return;
        }
        out.append(frame.closeWithSemicolon ? "};\n" : "}\n");
    }

    private static int nextIndent(List<LogicalLine> lines, int idx, int fallbackParentIndent) {
        for (int j = idx + 1; j < lines.size(); j++) {
            String t = lines.get(j).text.trim();
            if (!t.isEmpty() && !t.startsWith("@")) {
                return Math.max(fallbackParentIndent + 1, lines.get(j).indent);
            }
        }
        return fallbackParentIndent + 4;
    }

    private static boolean isVarDeclared(Deque<BlockFrame> stack, String varName) {
        for (BlockFrame f : stack) {
            if (f.declaredVars.contains(varName)) {
                return true;
            }
            if (f.isFunction) {
                break; // function scope boundary
            }
        }
        return false;
    }

    private static void parseParams(String rawParams, boolean dropSelf, List<String> names, List<String> defaultGuards) {
        if (rawParams.isEmpty()) return;
        List<String> parts = splitTopLevel(rawParams, ',');
        for (int i = 0; i < parts.size(); i++) {
            String p = parts.get(i).trim();
            if (p.isEmpty()) continue;
            if (dropSelf && i == 0 && (p.equals("self") || p.startsWith("self:"))) {
                continue;
            }
            if (p.startsWith("**")) p = p.substring(2).trim();
            else if (p.startsWith("*")) p = p.substring(1).trim();

            int eq = findTopLevelAssignIndex(p);
            String namePart = eq >= 0 ? p.substring(0, eq).trim() : p;
            String defPart = eq >= 0 ? p.substring(eq + 1).trim() : null;
            int colon = namePart.indexOf(':');
            if (colon >= 0) {
                namePart = namePart.substring(0, colon).trim();
            }
            if (!namePart.isEmpty()) {
                names.add(namePart);
                if (defPart != null) {
                    defaultGuards.add("if (" + namePart + " === undefined) " + namePart + " = " + translateExpr(defPart) + ";");
                }
            }
        }
    }

    private static String joinStrings(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    private static List<LogicalLine> splitLogicalLines(String src) {
        ArrayList<LogicalLine> result = new ArrayList<>();
        String[] rawLines = src.split("\\r?\\n", -1);
        StringBuilder buf = new StringBuilder();
        int startIndent = 0;
        int startLineNo = 1;
        int bracketDepth = 0;
        char inTripleQuote = 0;

        for (int idx = 0; idx < rawLines.length; idx++) {
            String raw = rawLines[idx];
            if (buf.length() == 0) {
                int spaces = 0;
                int k = 0;
                while (k < raw.length()) {
                    char ch = raw.charAt(k);
                    if (ch == ' ') spaces++;
                    else if (ch == '\t') spaces += 4;
                    else break;
                    k++;
                }
                String rest = raw.substring(k);
                if (rest.isEmpty() || rest.startsWith("#")) {
                    continue;
                }
                startIndent = spaces;
                startLineNo = idx + 1;
            } else if (inTripleQuote == 0) {
                buf.append(' ');
            } else {
                buf.append("\\n");
            }

            char inQuote = 0;
            for (int c = 0; c < raw.length(); c++) {
                char ch = raw.charAt(c);
                if (inTripleQuote != 0) {
                    if (ch == inTripleQuote && c + 2 < raw.length()
                            && raw.charAt(c + 1) == inTripleQuote && raw.charAt(c + 2) == inTripleQuote) {
                        buf.append(inTripleQuote);
                        inTripleQuote = 0;
                        c += 2;
                    } else if (ch == '\\') {
                        buf.append("\\\\");
                    } else if (ch == inTripleQuote) {
                        buf.append('\\').append(ch);
                    } else {
                        buf.append(ch);
                    }
                    continue;
                }
                if (inQuote != 0) {
                    buf.append(ch);
                    if (ch == '\\' && c + 1 < raw.length()) {
                        buf.append(raw.charAt(++c));
                    } else if (ch == inQuote) {
                        inQuote = 0;
                    }
                    continue;
                }
                if ((ch == '"' || ch == '\'') && c + 2 < raw.length()
                        && raw.charAt(c + 1) == ch && raw.charAt(c + 2) == ch) {
                    inTripleQuote = ch;
                    buf.append(ch);
                    c += 2;
                    continue;
                }
                if (ch == '"' || ch == '\'') {
                    inQuote = ch;
                    buf.append(ch);
                    continue;
                }
                if (ch == '#') {
                    break;
                }
                if (ch == '(' || ch == '[' || ch == '{') bracketDepth++;
                else if (ch == ')' || ch == ']' || ch == '}') bracketDepth = Math.max(0, bracketDepth - 1);
                buf.append(ch);
            }

            String cur = buf.toString().trim();
            boolean lineContinuation = inTripleQuote == 0 && cur.endsWith("\\");
            if (lineContinuation) {
                buf.setLength(buf.length() - 1);
                continue;
            }
            if (bracketDepth == 0 && inTripleQuote == 0) {
                if (!cur.isEmpty()) {
                    addLogicalLineOrSplitInlineSuite(result, startIndent, cur, startLineNo);
                }
                buf.setLength(0);
            }
        }
        if (buf.length() > 0) {
            String cur = buf.toString().trim();
            if (!cur.isEmpty()) {
                addLogicalLineOrSplitInlineSuite(result, startIndent, cur, startLineNo);
            }
        }
        return result;
    }

    /**
     * Handles Python single-line compound suites like `if not x: return` or `except Exception: pass`
     * by splitting them into a header line (`if not x:`) plus an indented body line (`return`).
     */
    private static void addLogicalLineOrSplitInlineSuite(List<LogicalLine> out, int indent, String cur, int lineNo) {
        if (!cur.endsWith(":") && (cur.startsWith("if ") || cur.startsWith("elif ") || cur.startsWith("else:")
                || cur.startsWith("for ") || cur.startsWith("while ") || cur.startsWith("except")
                || cur.startsWith("try:") || cur.startsWith("finally:") || cur.startsWith("def ")
                || cur.startsWith("with "))) {
            int colon = findTopLevelColon(cur, 0);
            if (colon > 0 && colon + 1 < cur.length()) {
                String head = cur.substring(0, colon + 1).trim();
                String body = cur.substring(colon + 1).trim();
                if (!body.isEmpty()) {
                    out.add(new LogicalLine(indent, head, lineNo));
                    out.add(new LogicalLine(indent + 4, body, lineNo));
                    return;
                }
            }
        }
        out.add(new LogicalLine(indent, cur, lineNo));
    }

    // --- Expression Translator ---

    private static String translateExpr(String expr) {
        if (expr == null) return "";
        String s = expr.trim();
        if (s.isEmpty()) return "";

        if (s.startsWith("lambda") && (s.length() == 6 || s.charAt(6) == ' ' || s.charAt(6) == ':' || s.charAt(6) == '\t')) {
            int colon = findTopLevelColon(s, 6);
            if (colon > 0) {
                String params = s.substring(6, colon).trim();
                String body = s.substring(colon + 1).trim();
                return "(function(" + params + ") { return " + translateExpr(body) + "; })";
            }
        }

        int[] ternaryIdx = findTopLevelTernary(s);
        if (ternaryIdx != null) {
            String truePart = s.substring(0, ternaryIdx[0]).trim();
            String condPart = s.substring(ternaryIdx[0] + 4, ternaryIdx[1]).trim();
            String falsePart = s.substring(ternaryIdx[1] + 6).trim();
            return "(" + translateExpr(condPart) + " ? " + translateExpr(truePart) + " : " + translateExpr(falsePart) + ")";
        }

        if (s.startsWith("[") && s.endsWith("]") && findMatchingBracket(s, 0) == s.length() - 1) {
            String inner = s.substring(1, s.length() - 1).trim();
            String comp = tryTranslateListComprehension(inner);
            if (comp != null) {
                return comp;
            }
        }

        return translateTokens(s);
    }

    private static int findTopLevelColon(String s, int from) {
        int depth = 0;
        char quote = 0;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
                continue;
            }
            if (c == '"' || c == '\'') quote = c;
            else if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == ':' && depth == 0) return i;
        }
        return -1;
    }

    private static String tryTranslateListComprehension(String inner) {
        int forPos = findTopLevelKeyword(inner, "for");
        if (forPos <= 0) return null;
        int inPos = findTopLevelKeywordFrom(inner, "in", forPos + 3);
        if (inPos <= forPos) return null;
        String mapExpr = inner.substring(0, forPos).trim();
        String varPart = inner.substring(forPos + 3, inPos).trim();
        if (!varPart.matches("[a-zA-Z_]\\w*")) {
            throw new IllegalArgumentException("Expected a single comprehension variable: " + varPart);
        }
        String rest = inner.substring(inPos + 2).trim();
        int ifPos = findTopLevelKeyword(rest, "if");
        String iterExpr = ifPos > 0 ? rest.substring(0, ifPos).trim() : rest;
        String filterExpr = ifPos > 0 ? rest.substring(ifPos + 2).trim() : null;

        StringBuilder sb = new StringBuilder();
        sb.append("__py_iter(").append(translateExpr(iterExpr)).append(")");
        if (filterExpr != null) {
            sb.append(".filter(function(").append(varPart).append("){ return ").append(translateExpr(filterExpr)).append("; })");
        }
        sb.append(".map(function(").append(varPart).append("){ return ").append(translateExpr(mapExpr)).append("; })");
        return sb.toString();
    }

    private static String translateTokens(String s) {
        StringBuilder out = new StringBuilder(s.length() + 32);
        int len = s.length();
        int i = 0;

        while (i < len) {
            char c = s.charAt(i);

            if ((c == 'f' || c == 'F' || c == 'r' || c == 'R') && i + 1 < len
                    && (s.charAt(i + 1) == '"' || s.charAt(i + 1) == '\'')
                    && (i == 0 || !isIdentPart(s.charAt(i - 1)))) {
                boolean isF = (c == 'f' || c == 'F');
                boolean isR = (c == 'r' || c == 'R');
                char q = s.charAt(i + 1);
                int end = scanStringEnd(s, i + 1, q);
                String body = s.substring(i + 2, end - 1);
                if (isF) {
                    out.append(translateFString(body));
                } else if (isR) {
                    out.append('"').append(escapeForJsDoubleQuote(body)).append('"');
                }
                i = end;
                continue;
            }

            if (c == '"' || c == '\'') {
                int end = scanStringEnd(s, i, c);
                out.append(s, i, end);
                i = end;
                int peek = i;
                while (peek < len && Character.isWhitespace(s.charAt(peek))) peek++;
                if (peek < len && (s.charAt(peek) == '"' || s.charAt(peek) == '\'')) {
                    out.append(" + ");
                    i = peek;
                }
                continue;
            }

            if (c == '(') {
                int close = findMatchingBracket(s, i);
                if (close > i) {
                    String inside = s.substring(i + 1, close);
                    boolean isCall = out.length() > 0 && isCallTargetEnd(out.charAt(out.length() - 1));
                    String generator = tryTranslateListComprehension(inside.trim());
                    if (generator != null) {
                        out.append('(').append(generator).append(')');
                    } else if (isCall) {
                        out.append('(').append(translateCallArgs(inside)).append(')');
                    } else {
                        out.append('(').append(translateExpr(inside)).append(')');
                    }
                    i = close + 1;
                    continue;
                }
            }

            if (c == '[') {
                int close = findMatchingBracket(s, i);
                if (close > i) {
                    String inside = s.substring(i + 1, close);
                    boolean isIndexing = out.length() > 0 && isCallTargetEnd(out.charAt(out.length() - 1));
                    if (isIndexing && hasTopLevelColon(inside)) {
                        String target = extractLastExpression(out);
                        List<String> sliceParts = splitTopLevel(inside, ':');
                        String p0 = sliceParts.size() > 0 && !sliceParts.get(0).trim().isEmpty() ? translateExpr(sliceParts.get(0)) : "null";
                        String p1 = sliceParts.size() > 1 && !sliceParts.get(1).trim().isEmpty() ? translateExpr(sliceParts.get(1)) : "null";
                        String p2 = sliceParts.size() > 2 && !sliceParts.get(2).trim().isEmpty() ? translateExpr(sliceParts.get(2)) : "null";
                        out.append("__py_slice(").append(target).append(", ").append(p0).append(", ").append(p1).append(", ").append(p2).append(')');
                    } else if (isIndexing) {
                        String translatedIdx = translateExpr(inside);
                        if (translatedIdx.startsWith("-")) {
                            String target = extractLastExpression(out);
                            out.append("__py_at(").append(target).append(", ").append(translatedIdx).append(')');
                        } else {
                            out.append('[').append(translatedIdx).append(']');
                        }
                    } else {
                        String comp = tryTranslateListComprehension(inside.trim());
                        if (comp != null) {
                            out.append(comp);
                        } else {
                            out.append('[').append(translateCommaList(inside)).append(']');
                        }
                    }
                    i = close + 1;
                    continue;
                }
            }

            if (c == '{') {
                int close = findMatchingBracket(s, i);
                if (close > i) {
                    String inside = s.substring(i + 1, close);
                    out.append('{').append(translateDictEntries(inside)).append('}');
                    i = close + 1;
                    continue;
                }
            }

            if (c == '*' && i + 1 < len && s.charAt(i + 1) == '*') {
                String lhs = extractLastExpression(out);
                i += 2;
                while (i < len && Character.isWhitespace(s.charAt(i))) i++;
                int rhsEnd = scanNextAtomEnd(s, i);
                String rhs = translateExpr(s.substring(i, rhsEnd));
                out.append("Math.pow(").append(lhs).append(", ").append(rhs).append(')');
                i = rhsEnd;
                continue;
            }
            if (c == '/' && i + 1 < len && s.charAt(i + 1) == '/') {
                String lhs = extractLastExpression(out);
                i += 2;
                while (i < len && Character.isWhitespace(s.charAt(i))) i++;
                int rhsEnd = scanNextAtomEnd(s, i);
                String rhs = translateExpr(s.substring(i, rhsEnd));
                out.append("Math.floor((").append(lhs).append(") / (").append(rhs).append("))");
                i = rhsEnd;
                continue;
            }

            if (isIdentStart(c)) {
                int start = i;
                while (i < len && isIdentPart(s.charAt(i))) i++;
                String word = s.substring(start, i);
                boolean afterDot = isPrecededByDot(out);

                if (!afterDot) {
                    if ("True".equals(word)) {
                        out.append("true");
                        continue;
                    }
                    if ("False".equals(word)) {
                        out.append("false");
                        continue;
                    }
                    if ("None".equals(word)) {
                        out.append("null");
                        continue;
                    }
                    if ("and".equals(word)) {
                        out.append("&&");
                        continue;
                    }
                    if ("or".equals(word)) {
                        out.append("||");
                        continue;
                    }
                    if ("not".equals(word)) {
                        int peek = skipSpaces(s, i);
                        if (peek + 2 <= len && s.startsWith("in", peek)
                                && (peek + 2 == len || !isIdentPart(s.charAt(peek + 2)))) {
                            String lhs = extractLastExpression(out);
                            int rhsStart = skipSpaces(s, peek + 2);
                            int rhsEnd = scanNextAtomEnd(s, rhsStart);
                            String rhs = translateExpr(s.substring(rhsStart, rhsEnd));
                            out.append("(!__py_in(").append(lhs).append(", ").append(rhs).append("))");
                            i = rhsEnd;
                            continue;
                        }
                        out.append("!");
                        continue;
                    }
                    if ("is".equals(word)) {
                        int peek = skipSpaces(s, i);
                        if (peek + 3 <= len && s.startsWith("not", peek)
                                && (peek + 3 == len || !isIdentPart(s.charAt(peek + 3)))) {
                            out.append("!==");
                            i = peek + 3;
                        } else {
                            out.append("===");
                        }
                        continue;
                    }
                    if ("in".equals(word)) {
                        String lhs = extractLastExpression(out);
                        int rhsStart = skipSpaces(s, i);
                        int rhsEnd = scanNextAtomEnd(s, rhsStart);
                        String rhs = translateExpr(s.substring(rhsStart, rhsEnd));
                        out.append("__py_in(").append(lhs).append(", ").append(rhs).append(')');
                        i = rhsEnd;
                        continue;
                    }
                }
                if (afterDot && "get".equals(word) && i < len && s.charAt(i) == '(') {
                    out.append("__py_get");
                    continue;
                }
                out.append(word);
                continue;
            }

            out.append(c);
            i++;
        }

        return out.toString();
    }

    private static String translateFString(String body) {
        // Emit ES5-safe string concatenation so even complex nested quotes work cleanly in Rhino
        StringBuilder sb = new StringBuilder("(");
        StringBuilder lit = new StringBuilder();
        boolean firstPart = true;
        int len = body.length();

        for (int i = 0; i < len; i++) {
            char c = body.charAt(i);
            if (c == '{' && i + 1 < len && body.charAt(i + 1) == '{') {
                lit.append('{');
                i++;
            } else if (c == '}' && i + 1 < len && body.charAt(i + 1) == '}') {
                lit.append('}');
                i++;
            } else if (c == '{') {
                if (lit.length() > 0) {
                    if (!firstPart) sb.append(" + ");
                    sb.append('"').append(escapeForJsDoubleQuoteKeepEscapes(lit.toString())).append('"');
                    lit.setLength(0);
                    firstPart = false;
                }
                int depth = 1;
                int j = i + 1;
                while (j < len && depth > 0) {
                    char cj = body.charAt(j);
                    if (cj == '{') depth++;
                    else if (cj == '}') depth--;
                    j++;
                }
                String inner = body.substring(i + 1, j - 1);
                int colon = findFormatSpecColon(inner);
                String formatSpec = colon > 0 ? inner.substring(colon + 1).trim() : null;
                String exprPart = colon > 0 ? inner.substring(0, colon).trim() : inner.trim();
                String jsExpr = translateExpr(exprPart);
                if (!firstPart) sb.append(" + ");
                if (formatSpec != null && formatSpec.endsWith("f") && formatSpec.startsWith(".")) {
                    String digits = formatSpec.substring(1, formatSpec.length() - 1);
                    sb.append("Number(").append(jsExpr).append(").toFixed(").append(digits).append(")");
                } else {
                    sb.append("str(").append(jsExpr).append(')');
                }
                firstPart = false;
                i = j - 1;
            } else {
                lit.append(c);
            }
        }
        if (lit.length() > 0 || firstPart) {
            if (!firstPart) sb.append(" + ");
            sb.append('"').append(escapeForJsDoubleQuoteKeepEscapes(lit.toString())).append('"');
        }
        sb.append(')');
        return sb.toString();
    }

    private static String escapeForJsDoubleQuoteKeepEscapes(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                sb.append(c).append(s.charAt(++i));
            } else if (c == '"') {
                sb.append("\\\"");
            } else if (c == '\n') {
                sb.append("\\n");
            } else if (c == '\r') {
                sb.append("\\r");
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int findFormatSpecColon(String inner) {
        int depth = 0;
        char q = 0;
        for (int i = 0; i < inner.length(); i++) {
            char c = inner.charAt(i);
            if (q != 0) {
                if (c == '\\') i++;
                else if (c == q) q = 0;
                continue;
            }
            if (c == '"' || c == '\'') q = c;
            else if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == ':' && depth == 0) return i;
        }
        return -1;
    }

    private static String translateCallArgs(String inside) {
        List<String> args = splitTopLevel(inside, ',');
        List<String> posArgs = new ArrayList<>();
        List<String> kwArgs = new ArrayList<>();
        for (String a : args) {
            String t = a.trim();
            if (t.isEmpty()) continue;
            int eq = findTopLevelAssignIndex(t);
            if (eq > 0) {
                String k = t.substring(0, eq).trim();
                String v = t.substring(eq + 1).trim();
                if (k.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                    kwArgs.add(k + ": " + translateExpr(v));
                    continue;
                }
            }
            posArgs.add(translateExpr(t));
        }
        if (!kwArgs.isEmpty()) {
            StringBuilder kwObj = new StringBuilder("{ __py_kw: true");
            for (String kv : kwArgs) {
                kwObj.append(", ").append(kv);
            }
            kwObj.append(" }");
            posArgs.add(kwObj.toString());
        }
        return joinStrings(posArgs, ", ");
    }

    private static String translateCommaList(String inside) {
        List<String> parts = splitTopLevel(inside, ',');
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(translateExpr(t));
        }
        return sb.toString();
    }

    private static String translateDictEntries(String inside) {
        List<String> parts = splitTopLevel(inside, ',');
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            int colon = findTopLevelChar(t, ':');
            if (sb.length() > 0) sb.append(", ");
            if (colon > 0) {
                String k = t.substring(0, colon).trim();
                String v = t.substring(colon + 1).trim();
                sb.append(translateExpr(k)).append(": ").append(translateExpr(v));
            } else {
                sb.append(translateExpr(t));
            }
        }
        return sb.toString();
    }

    private static int[] findTopLevelTernary(String s) {
        int ifPos = findTopLevelKeyword(s, "if");
        if (ifPos <= 0) return null;
        int elsePos = findTopLevelKeywordFrom(s, "else", ifPos + 2);
        if (elsePos <= ifPos) return null;
        int forPos = findTopLevelKeyword(s, "for");
        if (forPos > 0 && forPos < ifPos) return null;
        return new int[]{ifPos - 1, elsePos - 1};
    }

    private static int findTopLevelKeyword(String s, String kw) {
        return findTopLevelKeywordFrom(s, kw, 0);
    }

    private static int findTopLevelKeywordFrom(String s, String kw, int startIdx) {
        int depth = 0;
        char q = 0;
        int kwLen = kw.length();
        for (int i = startIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (q != 0) {
                if (c == '\\') i++;
                else if (c == q) q = 0;
                continue;
            }
            if (c == '"' || c == '\'') q = c;
            else if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (depth == 0 && i + kwLen <= s.length() && s.startsWith(kw, i)) {
                boolean leftOk = i == 0 || !isIdentPart(s.charAt(i - 1));
                boolean rightOk = i + kwLen == s.length() || !isIdentPart(s.charAt(i + kwLen));
                if (leftOk && rightOk) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static int findTopLevelAssignIndex(String s) {
        int depth = 0;
        char q = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (q != 0) {
                if (c == '\\') i++;
                else if (c == q) q = 0;
                continue;
            }
            if (c == '"' || c == '\'') q = c;
            else if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == '=' && depth == 0) {
                char prev = i > 0 ? s.charAt(i - 1) : 0;
                char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
                if (prev != '=' && prev != '!' && prev != '<' && prev != '>' && prev != '+' && prev != '-' && prev != '*' && prev != '/' && prev != '%' && next != '=') {
                    return i;
                }
            }
        }
        return -1;
    }

    private static int findTopLevelChar(String s, char target) {
        int depth = 0;
        char q = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (q != 0) {
                if (c == '\\') i++;
                else if (c == q) q = 0;
                continue;
            }
            if (c == '"' || c == '\'') q = c;
            else if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == target && depth == 0) return i;
        }
        return -1;
    }

    private static boolean hasTopLevelColon(String s) {
        return findTopLevelChar(s, ':') >= 0;
    }

    private static List<String> splitTopLevel(String s, char sep) {
        ArrayList<String> parts = new ArrayList<>();
        int depth = 0;
        char q = 0;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (q != 0) {
                if (c == '\\') i++;
                else if (c == q) q = 0;
                continue;
            }
            if (c == '"' || c == '\'') q = c;
            else if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == sep && depth == 0) {
                parts.add(s.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(s.substring(start));
        return parts;
    }

    private static int findMatchingBracket(String s, int openIdx) {
        char open = s.charAt(openIdx);
        char close = open == '(' ? ')' : (open == '[' ? ']' : '}');
        int depth = 0;
        char q = 0;
        for (int i = openIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (q != 0) {
                if (c == '\\') i++;
                else if (c == q) q = 0;
                continue;
            }
            if (c == '"' || c == '\'') q = c;
            else if (c == open) depth++;
            else if (c == close) {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static int scanStringEnd(String s, int quoteIdx, char q) {
        for (int i = quoteIdx + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == q) {
                return i + 1;
            }
        }
        return s.length();
    }

    private static String extractLastExpression(StringBuilder out) {
        int end = out.length();
        while (end > 0 && Character.isWhitespace(out.charAt(end - 1))) end--;
        int i = end - 1;
        int depth = 0;
        char q = 0;
        while (i >= 0) {
            char c = out.charAt(i);
            if (q != 0) {
                if (c == q && (i == 0 || out.charAt(i - 1) != '\\')) q = 0;
                i--;
                continue;
            }
            if (c == ')' || c == ']' || c == '}') {
                depth++;
                i--;
                continue;
            }
            if (c == '(' || c == '[' || c == '{') {
                if (depth > 0) {
                    depth--;
                    i--;
                    continue;
                }
                break;
            }
            if (depth == 0 && (c == '"' || c == '\'' || c == '`')) {
                q = c;
                i--;
                continue;
            }
            if (depth == 0 && !isIdentPart(c) && c != '.') {
                break;
            }
            i--;
        }
        int start = i + 1;
        String expr = out.substring(start, end);
        out.setLength(start);
        return expr;
    }

    private static int scanNextAtomEnd(String s, int start) {
        int len = s.length();
        int i = start;
        if (i < len && (s.charAt(i) == '-' || s.charAt(i) == '+')) i++;
        if (i < len && (s.charAt(i) == '"' || s.charAt(i) == '\'')) {
            i = scanStringEnd(s, i, s.charAt(i));
        } else if (i < len && (s.charAt(i) == '(' || s.charAt(i) == '[' || s.charAt(i) == '{')) {
            int close = findMatchingBracket(s, i);
            i = close > i ? close + 1 : len;
        } else {
            while (i < len && (isIdentPart(s.charAt(i)) || s.charAt(i) == '.')) i++;
        }
        while (i < len) {
            char ch = s.charAt(i);
            if (ch == '(' || ch == '[') {
                int close = findMatchingBracket(s, i);
                i = close > i ? close + 1 : len;
            } else if (ch == '.') {
                i++;
                while (i < len && isIdentPart(s.charAt(i))) i++;
            } else {
                break;
            }
        }
        return i;
    }

    private static int skipSpaces(String s, int idx) {
        while (idx < s.length() && Character.isWhitespace(s.charAt(idx))) idx++;
        return idx;
    }

    private static boolean isIdentStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isIdentPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static boolean isCallTargetEnd(char c) {
        return isIdentPart(c) || c == ')' || c == ']' || c == '"' || c == '\'' || c == '`';
    }

    private static boolean isPrecededByDot(StringBuilder out) {
        int i = out.length() - 1;
        while (i >= 0 && Character.isWhitespace(out.charAt(i))) i--;
        return i >= 0 && out.charAt(i) == '.';
    }

    private static String escapeForJsDoubleQuote(String raw) {
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    // --- Rhino-1.7.14-Safe Python 3 + exteraGram BasePlugin Compatibility Runtime ---

    private static final String PYTHON_RUNTIME_PRELUDE =
            "if (typeof __rawLotus === 'undefined') { var __rawLotus = lotus; }\n"
            + "if (typeof __lotus_cb_seq === 'undefined') {\n"
            + "  var __lotus_cb_seq = 0;\n"
            + "  var __lotus_callbacks = {};\n"
            + "  var __lotus_reg_cb = function(fn, selfRef) {\n"
            + "    if (typeof fn !== 'function') return '';\n"
            + "    var id = '__cb_' + (++__lotus_cb_seq);\n"
            + "    __lotus_callbacks[id] = function(payload) { return fn.call(selfRef || null, payload); };\n"
            + "    return id;\n"
            + "  };\n"
            + "  var __lotus_invoke_cb = function(id, payload) {\n"
            + "    var fn = __lotus_callbacks[id];\n"
            + "    if (typeof fn === 'function') return fn(payload);\n"
            + "  };\n"
            + "}\n"
            + "if (typeof MenuItemType === 'undefined') {\n"
            + "  var MenuItemType = {\n"
            + "    MESSAGE_ACTION_MENU: 'MESSAGE_ACTION_MENU',\n"
            + "    CHAT_ACTION_MENU: 'CHAT_ACTION_MENU',\n"
            + "    PROFILE_ACTION_MENU: 'PROFILE_ACTION_MENU',\n"
            + "    CHAT_BUTTON: 'CHAT_BUTTON',\n"
            + "    MESSAGE: 'MESSAGE_ACTION_MENU',\n"
            + "    CHAT: 'CHAT_ACTION_MENU',\n"
            + "    PROFILE: 'PROFILE_ACTION_MENU',\n"
            + "    BUTTON: 'CHAT_BUTTON'\n"
            + "  };\n"
            + "}\n"
            + "if (typeof BulletinHelper === 'undefined') {\n"
            + "  var BulletinHelper = {\n"
            + "    show_info: function(m) { if (__rawLotus.bulletinInfo) __rawLotus.bulletinInfo(String(m)); else __rawLotus.toast(String(m)); },\n"
            + "    show_success: function(m) { if (__rawLotus.bulletinSuccess) __rawLotus.bulletinSuccess(String(m)); else __rawLotus.toast(String(m)); },\n"
            + "    show_error: function(m) { if (__rawLotus.bulletinError) __rawLotus.bulletinError(String(m)); else __rawLotus.error(String(m)); },\n"
            + "    showInfo: function(m) { this.show_info(m); },\n"
            + "    showSuccess: function(m) { this.show_success(m); },\n"
            + "    showError: function(m) { this.show_error(m); }\n"
            + "  };\n"
            + "}\n"
            + "lotus = {\n"
            + "  log: function(m) { __rawLotus.log(m); },\n"
            + "  warn: function(m) { __rawLotus.warn(m); },\n"
            + "  error_log: function(m) { __rawLotus.errorLog(m); },\n"
            + "  errorLog: function(m) { __rawLotus.errorLog(m); },\n"
            + "  toast: function(t) { __rawLotus.toast(String(t)); },\n"
            + "  error: function(t) { __rawLotus.error(String(t)); },\n"
            + "  bulletin_info: function(t) { BulletinHelper.show_info(t); },\n"
            + "  bulletin_success: function(t) { BulletinHelper.show_success(t); },\n"
            + "  bulletin_error: function(t) { BulletinHelper.show_error(t); },\n"
            + "  copy: function(t) { __rawLotus.copy(String(t)); },\n"
            + "  get_setting: function(k, d) { return String(__rawLotus.getSetting(String(k), d === undefined ? '' : d)); },\n"
            + "  getSetting: function(k, d) { return String(__rawLotus.getSetting(String(k), d === undefined ? '' : d)); },\n"
            + "  get_bool: function(k, d) { return !!__rawLotus.getBoolSetting(String(k), !!d); },\n"
            + "  getBoolSetting: function(k, d) { return !!__rawLotus.getBoolSetting(String(k), !!d); },\n"
            + "  get_int: function(k, d) { return Number(__rawLotus.getIntSetting(String(k), d | 0)); },\n"
            + "  getIntSetting: function(k, d) { return Number(__rawLotus.getIntSetting(String(k), d | 0)); },\n"
            + "  set_setting: function(k, v) { __rawLotus.setSetting(String(k), v); },\n"
            + "  setSetting: function(k, v) { __rawLotus.setSetting(String(k), v); },\n"
            + "  get_storage: function(k, d) { return String(__rawLotus.getStorage(String(k), d === undefined ? '' : d)); },\n"
            + "  set_storage: function(k, v) { __rawLotus.setStorage(String(k), v); },\n"
            + "  remove_storage: function(k) { __rawLotus.removeStorage(String(k)); },\n"
            + "  show_sheet: function(t, b, actions) {\n"
            + "    if (Array.isArray(actions) && __rawLotus.showActionSheet) {\n"
            + "      var norm = [];\n"
            + "      for (var i = 0; i < actions.length; i++) {\n"
            + "        var a = actions[i] || {};\n"
            + "        var cb = typeof a.on_click === 'function' ? a.on_click : a.onClick;\n"
            + "        norm.push({ text: String(a.text || a.title || ''), copy: a.copy ? String(a.copy) : '', primary: !!a.primary, callbackId: cb ? __lotus_reg_cb(cb, null) : '' });\n"
            + "      }\n"
            + "      __rawLotus.showActionSheet(String(t || ''), String(b || ''), JSON.stringify(norm));\n"
            + "    } else { __rawLotus.showSheet(String(t), String(b)); }\n"
            + "  },\n"
            + "  showSheet: function(t, b) { __rawLotus.showSheet(String(t), String(b)); },\n"
            + "  show_sheet_with_copy: function(t, b, c) { __rawLotus.showSheetWithCopy(String(t), String(b), c == null ? null : String(c)); },\n"
            + "  showSheetWithCopy: function(t, b, c) { __rawLotus.showSheetWithCopy(String(t), String(b), c == null ? null : String(c)); },\n"
            + "  show_alert: function(t, m, okTxt, cancelTxt, onOk) { __rawLotus.showAlert(String(t || ''), String(m || ''), okTxt ? String(okTxt) : null, cancelTxt ? String(cancelTxt) : null, typeof onOk === 'function' ? __lotus_reg_cb(onOk, null) : null); },\n"
            + "  show_prompt: function(t, hint, defVal, onSubmit) { __rawLotus.showPrompt(String(t || ''), hint ? String(hint) : '', defVal ? String(defVal) : '', typeof onSubmit === 'function' ? __lotus_reg_cb(onSubmit, null) : null); },\n"
            + "  open_url: function(u) { if (__rawLotus.openUrl) __rawLotus.openUrl(String(u)); },\n"
            + "  add_menu_item: function(d, selfRef) {\n"
            + "    if (!d) return '';\n"
            + "    var cb = typeof d.on_click === 'function' ? d.on_click : d.onClick;\n"
            + "    var cbId = __lotus_reg_cb(cb, selfRef || null);\n"
            + "    return String(__rawLotus.addMenuItem(String(d.menu_type || d.menuType || 'MESSAGE_ACTION_MENU'), d.item_id || d.itemId || '', String(d.text || d.title || ''), String(d.icon || ''), String(d.subtext || ''), String(d.color || ''), cbId));\n"
            + "  },\n"
            + "  remove_menu_item: function(id) { if (__rawLotus.removeMenuItem) __rawLotus.removeMenuItem(String(id)); },\n"
            + "  add_chat_button: function(d, selfRef) {\n"
            + "    if (!d) return '';\n"
            + "    var cb = typeof d.on_click === 'function' ? d.on_click : d.onClick;\n"
            + "    var cbId = __lotus_reg_cb(cb, selfRef || null);\n"
            + "    return String(__rawLotus.addChatButton(d.item_id || d.itemId || '', String(d.text || d.title || ''), String(d.icon || 'msg_instant'), String(d.color || ''), cbId));\n"
            + "  },\n"
            + "  get_current_chat: function() { return __rawLotus.getCurrentChatJson ? JSON.parse(String(__rawLotus.getCurrentChatJson())) : { dialog_id: 0, isOpen: false }; },\n"
            + "  get_draft: function() { return __rawLotus.getDraft ? String(__rawLotus.getDraft()) : ''; },\n"
            + "  set_draft: function(t) { if (__rawLotus.setDraft) __rawLotus.setDraft(String(t == null ? '' : t)); },\n"
            + "  append_draft: function(t) { if (__rawLotus.appendDraft) __rawLotus.appendDraft(String(t == null ? '' : t)); },\n"
            + "  send_message: __jsLotus.sendMessage, sendMessage: __jsLotus.sendMessage,\n"
            + "  getDeviceInfo: __jsLotus.getDeviceInfo, get_device_info: __jsLotus.getDeviceInfo,\n"
            + "  getNetworkInfo: __jsLotus.getNetworkInfo, get_network_info: __jsLotus.getNetworkInfo,\n"
            + "  editMessage: __jsLotus.editMessage, deleteMessage: __jsLotus.deleteMessage,\n"
            + "  forwardMessage: __jsLotus.forwardMessage, sendMedia: __jsLotus.sendMedia,\n"
            + "  http_get: function(u, h, cb) { __rawLotus.httpGetAsync(String(u), h ? (typeof h === 'string' ? h : JSON.stringify(h)) : null, String(cb)); },\n"
            + "  httpGetAsync: function(u, h, cb) { __rawLotus.httpGetAsync(String(u), h ? (typeof h === 'string' ? h : JSON.stringify(h)) : null, String(cb)); },\n"
            + "  format_date: function(ts) { return String(__rawLotus.formatDate(Number(ts))); },\n"
            + "  formatDate: function(ts) { return String(__rawLotus.formatDate(Number(ts))); },\n"
            + "  base64_encode: function(s) { return String(__rawLotus.base64Encode(String(s))); },\n"
            + "  base64_decode: function(s) { return String(__rawLotus.base64Decode(String(s))); },\n"
            + "  url_encode: function(s) { return String(__rawLotus.urlEncode(String(s))); },\n"
            + "  app_info: function() { return JSON.parse(String(__rawLotus.getAppInfoJson())); }\n"
            + "};\n"
            + "function get_last_fragment() { return null; }\n"
            + "function get_messages_controller() { return null; }\n"
            + "function get_user_config() { return null; }\n"
            + "function get_account_instance() { return null; }\n"
            + "function get_connections_manager() { return null; }\n"
            + "function get_selected_account() { return Number(__rawLotus.selectedAccount()); }\n"
            + "var __hookAccount = null;\n"
            + "function get_hook_account() { return __hookAccount == null ? get_selected_account() : __hookAccount; }\n"
            + "function __withAccount(account, callback) {\n"
            + "  var before = __hookAccount;\n"
            + "  __hookAccount = account;\n"
            + "  try { return callback(); } finally { __hookAccount = before; }\n"
            + "}\n"
            + "var PLUGINS_QUEUE = 'plugins';\n"
            + "function run_on_queue() {\n"
            + "  var opts = __py_kw_arg(arguments, ['fn', 'queue_name', 'delay']);\n"
            + "  var account = get_hook_account();\n"
            + "  return __jsLotus.setTimeout(function() { __withAccount(account, opts.fn); }, Number(opts.delay || 0));\n"
            + "}\n"
            + "function run_on_ui_thread(fn, delay) {\n"
            + "  // Native UI SDK methods marshal to Android's UI thread themselves.\n"
            + "  return delay ? run_on_queue(fn, PLUGINS_QUEUE, delay) : fn();\n"
            + "}\n"
            + "function log(m) { lotus.log(m); }\n"
            + "function __sendText(p, mode, account) {\n"
            + "  if (account == null) account = get_hook_account();\n"
            + "  if (Number(account) !== get_selected_account()) throw new Error('Inactive Telegram account');\n"
            + "  if (p.document || p.photo || p.file_path) throw new Error('Use lotus.sendMedia with a cached message');\n"
            + "  var opts = { silent: p.silent === true || p.notify === false, replyToMsgId: p.replyToMsgId || p.reply_to_msg_id,\n"
            + "    entities: p.entities, parseMode: mode || p.parse_mode || p.parseMode, quote: p.quote, code: p.code };\n"
            + "  lotus.send_message(Number(p.peer || p.dialog_id || 0), String(p.message || p.text || ''), opts);\n"
            + "}\n"
            + "function send_message() {\n"
            + "  var o = __py_kw_arg(arguments, ['params', 'parse_mode']);\n"
            + "  var p = o.params;\n"
            + "  __sendText(typeof p === 'string' ? {message:p} : p, o.parse_mode, o.account);\n"
            + "}\n"
            + "function send_text() {\n"
            + "  var p = __py_kw_arg(arguments, ['peer','text']);\n"
            + "  __sendText(p, p.parse_mode, p.account);\n"
            + "}\n"
            + "function get_client(account) {\n"
            + "  var a = account == null ? get_hook_account() : account;\n"
            + "  return {account:a, send_message:function(p,m){__sendText(p,m,a);},\n"
            + "    send_text:function(){var p = __py_kw_arg(arguments,['peer','text']); __sendText(p,p.parse_mode,a);}};\n"
            + "}\n"
            + "function MenuItemData() {\n"
            + "  return __py_kw_arg(arguments, ['menu_type', 'text', 'on_click', 'icon', 'subtext', 'item_id', 'color']);\n"
            + "}\n"
            + "function print() { lotus.log(Array.prototype.slice.call(arguments).join(' ')); }\n"
            + "function len(x) { if (x == null) return 0; if (typeof x === 'string' || Array.isArray(x)) return x.length; if (typeof x.size === 'function') return Number(x.size()); if (typeof x.length === 'number') return x.length; return Object.keys(x).length; }\n"
            + "function str(x) { return x == null ? '' : String(x); }\n"
            + "function int(x, base) { return base ? parseInt(String(x), base) : (parseInt(x, 10) || 0); }\n"
            + "function float(x) { return parseFloat(x) || 0.0; }\n"
            + "function bool(x) { if (x == null) return false; if (Array.isArray(x)) return x.length > 0; if (typeof x.size === 'function') return Number(x.size()) > 0; if (typeof x === 'object') return Object.keys(x).length > 0; return !!x; }\n"
            + "function abs(x) { return Math.abs(x); }\n"
            + "function round(x, n) { if (!n) return Math.round(x); var p = Math.pow(10, n); return Math.round(x * p) / p; }\n"
            + "function min() { var a = arguments.length === 1 && Array.isArray(arguments[0]) ? arguments[0] : Array.prototype.slice.call(arguments); return Math.min.apply(null, a); }\n"
            + "function max() { var a = arguments.length === 1 && Array.isArray(arguments[0]) ? arguments[0] : Array.prototype.slice.call(arguments); return Math.max.apply(null, a); }\n"
            + "function sum(a) { var s = 0; for (var i = 0; i < a.length; i++) s += a[i]; return s; }\n"
            + "function any(a) { var arr = __py_iter(a); for (var i = 0; i < arr.length; i++) if (bool(arr[i])) return true; return false; }\n"
            + "function all(a) { var arr = __py_iter(a); for (var i = 0; i < arr.length; i++) if (!bool(arr[i])) return false; return true; }\n"
            + "function callable(x) { return typeof x === 'function'; }\n"
            + "function hasattr(o, k) { return o != null && (k in o || o[k] !== undefined); }\n"
            + "function getattr(o, k, d) { if (o != null && o[k] !== undefined) return o[k]; return d === undefined ? null : d; }\n"
            + "function setattr(o, k, v) { if (o != null) o[k] = v; }\n"
            + "function isinstance(x, t) {\n"
            + "  if (Array.isArray(t)) { for (var i = 0; i < t.length; i++) if (isinstance(x, t[i])) return true; return false; }\n"
            + "  if (t === str) return typeof x === 'string';\n"
            + "  if (t === int || t === float) return typeof x === 'number';\n"
            + "  if (t === bool) return typeof x === 'boolean';\n"
            + "  if (t === list || t === tuple) return Array.isArray(x);\n"
            + "  if (t === dict) return x != null && typeof x === 'object' && !Array.isArray(x);\n"
            + "  try { return typeof t === 'function' && (x instanceof t); } catch (e) { return false; }\n"
            + "}\n"
            + "function range(a, b, step) { if (b === undefined) { b = a; a = 0; } step = step === undefined ? 1 : step; var out = []; if (step > 0) { for (var i = a; i < b; i += step) out.push(i); } else if (step < 0) { for (var i = a; i > b; i += step) out.push(i); } return out; }\n"
            + "function enumerate(a, start) { start = start || 0; return __py_iter(a).map(function(v, i) { return [i + start, v]; }); }\n"
            + "function sorted(a) { return __py_iter(a).slice().sort(); }\n"
            + "function reversed(a) { return __py_iter(a).slice().reverse(); }\n"
            + "function list(a) { return a ? __py_iter(a).slice() : []; }\n"
            + "function tuple(a) { return a ? __py_iter(a).slice() : []; }\n"
            + "function set(a) { var arr = __py_iter(a); var out = []; for (var i = 0; i < arr.length; i++) if (out.indexOf(arr[i]) < 0) out.push(arr[i]); return out; }\n"
            + "function dict(o) { var r = {}; if (o) { var ks = Object.keys(o); for (var i = 0; i < ks.length; i++) r[ks[i]] = o[ks[i]]; } return r; }\n"
            + "function __py_iter(x) { if (x == null) return []; if (Array.isArray(x)) return x; if (typeof x === 'string') return x.split(''); return Object.keys(x); }\n"
            + "function __py_in(a, b) { if (b == null) return false; if (typeof b === 'string') return b.indexOf(String(a)) >= 0; if (Array.isArray(b)) return b.indexOf(a) >= 0; return Object.prototype.hasOwnProperty.call(b, a); }\n"
            + "function __py_at(x, i) { if (x == null) return undefined; var idx = i < 0 ? x.length + i : i; return x[idx]; }\n"
            + "function __py_slice(x, start, end, step) {\n"
            + "  if (x == null) return x;\n"
            + "  var isStr = typeof x === 'string';\n"
            + "  var n = x.length;\n"
            + "  step = step == null ? 1 : step;\n"
            + "  if (step === 0) return isStr ? '' : [];\n"
            + "  var out = [];\n"
            + "  if (step > 0) {\n"
            + "    var s = start == null ? 0 : (start < 0 ? Math.max(0, n + start) : Math.min(n, start));\n"
            + "    var e = end == null ? n : (end < 0 ? Math.max(0, n + end) : Math.min(n, end));\n"
            + "    for (var i = s; i < e; i += step) out.push(x[i]);\n"
            + "  } else {\n"
            + "    var s = start == null ? n - 1 : (start < 0 ? Math.max(-1, n + start) : Math.min(n - 1, start));\n"
            + "    var e = end == null ? -1 : (end < 0 ? Math.max(-1, n + end) : Math.min(n - 1, end));\n"
            + "    for (var i = s; i > e; i += step) out.push(x[i]);\n"
            + "  }\n"
            + "  return isStr ? out.join('') : out;\n"
            + "}\n"
            + "String.prototype.upper = function() { return this.toUpperCase(); };\n"
            + "String.prototype.lower = function() { return this.toLowerCase(); };\n"
            + "String.prototype.strip = function() { return this.trim(); };\n"
            + "String.prototype.lstrip = function() { return this.replace(/^\\s+/, ''); };\n"
            + "String.prototype.rstrip = function() { return this.replace(/\\s+$/, ''); };\n"
            + "String.prototype.startswith = function(p) { return this.indexOf(p) === 0; };\n"
            + "String.prototype.endswith = function(s) { return s.length <= this.length && this.indexOf(s, this.length - s.length) !== -1; };\n"
            + "String.prototype.capitalize = function() { return this.length ? this.charAt(0).toUpperCase() + this.slice(1).toLowerCase() : ''; };\n"
            + "String.prototype.title = function() { return this.replace(/\\S+/g, function(w) { return w.charAt(0).toUpperCase() + w.slice(1).toLowerCase(); }); };\n"
            + "String.prototype.isdigit = function() { return /^\\d+$/.test(this); };\n"
            + "String.prototype.join = function(arr) { return Array.isArray(arr) ? arr.join(String(this)) : ''; };\n"
            + "String.prototype.find = function(sub) { return this.indexOf(sub); };\n"
            + "String.prototype.splitlines = function() { return this.split(/\\r?\\n/); };\n"
            + "var __origStrReplace = String.prototype.replace;\n"
            + "String.prototype.replace = function(a, b) { if (typeof a === 'string') return this.split(a).join(String(b)); return __origStrReplace.call(this, a, b); };\n"
            + "var __origStrSplit = String.prototype.split;\n"
            + "String.prototype.split = function(sep, maxsplit) { if (sep === undefined) { var t = this.trim(); return t ? t.split(/\\s+/) : []; } return __origStrSplit.call(this, sep, maxsplit); };\n"
            + "Array.prototype.append = function(x) { this.push(x); };\n"
            + "Array.prototype.extend = function(xs) { for (var i = 0; i < xs.length; i++) this.push(xs[i]); };\n"
            + "Array.prototype.clear = function() { this.length = 0; };\n"
            + "Array.prototype.remove = function(x) { var idx = this.indexOf(x); if (idx >= 0) this.splice(idx, 1); };\n"
            + "Object.defineProperty(Object.prototype, '__py_get', { value: function(k, d) { if (typeof this.get === 'function') return this.get.apply(this, arguments); return Object.prototype.hasOwnProperty.call(this, k) ? this[k] : (d === undefined ? null : d); }, enumerable: false, configurable: true });\n"
            + "Object.defineProperty(Object.prototype, 'clear', { value: function() { var ks = Object.keys(this); for (var i = 0; i < ks.length; i++) delete this[ks[i]]; }, enumerable: false, configurable: true });\n"
            + "Object.defineProperty(Object.prototype, 'update', { value: function(other) { if (other && typeof other === 'object') { var ks = Object.keys(other); for (var i = 0; i < ks.length; i++) this[ks[i]] = other[ks[i]]; } }, enumerable: false, configurable: true });\n"
            + "Object.defineProperty(Object.prototype, 'copy', { value: function() { var r = {}; var ks = Object.keys(this); for (var i = 0; i < ks.length; i++) r[ks[i]] = this[ks[i]]; return r; }, enumerable: false, configurable: true });\n"
            + "Object.defineProperty(Object.prototype, 'setdefault', { value: function(k, d) { if (!Object.prototype.hasOwnProperty.call(this, k)) this[k] = d === undefined ? null : d; return this[k]; }, enumerable: false, configurable: true });\n"
            + "Object.defineProperty(Object.prototype, 'pop', { value: function(k, d) { if (Object.prototype.hasOwnProperty.call(this, k)) { var v = this[k]; delete this[k]; return v; } return d === undefined ? null : d; }, enumerable: false, configurable: true });\n"
            + "Object.defineProperty(Object.prototype, 'items', { value: function() { var self = this; return Object.keys(self).map(function(k) { return [k, self[k]]; }); }, enumerable: false, configurable: true });\n"
            + "Object.defineProperty(Object.prototype, 'keys', { value: function() { return Object.keys(this); }, enumerable: false, configurable: true });\n"
            + "Object.defineProperty(Object.prototype, 'values', { value: function() { var self = this; return Object.keys(self).map(function(k) { return self[k]; }); }, enumerable: false, configurable: true });\n"
            + "var json = { loads: function(s) { return JSON.parse(String(s)); }, dumps: function(o) { return JSON.stringify(o); } };\n"
            + "var math = Math;\n"
            + "var random = { randint: function(a, b) { return Math.floor(Math.random() * (b - a + 1)) + a; }, choice: function(arr) { return arr[Math.floor(Math.random() * arr.length)]; }, random: function() { return Math.random(); } };\n"
            + "var time = { time: function() { return Date.now() / 1000.0; } };\n"
            + "var re = { sub: function(p, r, s) { return __origStrReplace.call(String(s), new RegExp(p, 'g'), String(r)); }, search: function(p, s) { return new RegExp(p).exec(String(s)); }, findall: function(p, s) { return String(s).match(new RegExp(p, 'g')) || []; }, split: function(p, s) { return __origStrSplit.call(String(s), new RegExp(p)); } };\n"
            + "var HookStrategy = { DEFAULT: 'pass', MODIFY: 'modify', MODIFY_FINAL: 'modify_final', CANCEL: 'cancel' };\n"
            + "function HookResult(a, b) {\n"
            + "  var kw = a && a.__py_kw, p = (kw ? a.params : b) || {}, o = kw ? a : p;\n"
            + "  return { action: (kw ? a.strategy : a) || 'pass', text: (kw && a.text) || p.message || (typeof b === 'string' ? b : null),\n"
            + "    parseMode: o.parseMode || p.parseMode, entities: o.entities || p.entities, code: o.code || p.code, quote: o.quote || p.quote };\n"
            + "}\n"
            + "function __py_kw_arg(args, positionalKeys) {\n"
            + "  var out = {};\n"
            + "  for (var i = 0; i < args.length; i++) {\n"
            + "    if (args[i] && args[i].__py_kw) { var ks = Object.keys(args[i]); for (var j = 0; j < ks.length; j++) { if (ks[j] !== '__py_kw') out[ks[j]] = args[i][ks[j]]; } }\n"
            + "    else if (i < positionalKeys.length) { out[positionalKeys[i]] = args[i]; }\n"
            + "  }\n"
            + "  return out;\n"
            + "}\n"
            + "function Header() { var o = __py_kw_arg(arguments, ['text']); return { type: 'header', title: o.text || o.title || '' }; }\n"
            + "function Switch() { var o = __py_kw_arg(arguments, ['key', 'text', 'default', 'subtext', 'on_change']); var cb = typeof o.on_change === 'function' ? __lotus_reg_cb(o.on_change, null) : ''; return { type: 'switch', key: o.key || '', title: o.text || o.title || '', subtitle: o.subtext || o.subtitle || '', default: o.default !== undefined ? o.default : false, onChange: cb }; }\n"
            + "function Input() { var o = __py_kw_arg(arguments, ['key', 'text', 'default', 'subtext', 'on_change']); var cb = typeof o.on_change === 'function' ? __lotus_reg_cb(o.on_change, null) : ''; return { type: 'input', key: o.key || '', title: o.text || o.title || '', subtitle: o.subtext || o.subtitle || '', default: o.default !== undefined ? String(o.default) : '', onChange: cb }; }\n"
            + "function EditText() { return Input.apply(null, arguments); }\n"
            + "function Selector() { var o = __py_kw_arg(arguments, ['key', 'text', 'default', 'items', 'on_change']); var cb = typeof o.on_change === 'function' ? __lotus_reg_cb(o.on_change, null) : ''; return { type: 'selector', key: o.key || '', title: o.text || o.title || '', subtitle: o.subtext || o.subtitle || '', default: o.default !== undefined ? String(o.default) : '0', options: o.items || o.options || [], onChange: cb }; }\n"
            + "function Text() { var o = __py_kw_arg(arguments, ['text', 'subtext']); return { type: 'text', title: o.text || o.title || '', subtitle: o.subtext || o.subtitle || '' }; }\n"
            + "function Divider() { var o = __py_kw_arg(arguments, ['text']); return { type: 'divider', subtitle: o.text || o.subtitle || '' }; }\n"
            + "function Button() { var o = __py_kw_arg(arguments, ['text', 'on_click', 'subtext', 'action']); var act = typeof o.on_click === 'function' ? __lotus_reg_cb(o.on_click, null) : (o.action || o.key || ''); return { type: 'button', title: o.text || o.title || '', action: act, subtitle: o.subtext || o.subtitle || '' }; }\n"
            + "var EditText = Input;\n"
            + "var CheckBox = Switch;\n"
            + "var Action = Button;\n"
            + "function MethodHook() {}\n"
            + "var MethodReplacement = MethodHook;\n"
            + "var XC_MethodHook = MethodHook;\n"
            + "var XposedHook = MethodHook;\n"
            + "function find_class(name) {\n"
            + "  throw new Error('Java reflection (find_class) is blocked. Use lotus.getDeviceInfo() with device_info permission.');\n"
            + "}\n"
            + "function BasePlugin() { this.id = typeof __id__ === 'string' ? __id__ : ''; this.name = typeof __name__ === 'string' ? __name__ : this.id; }\n"
            + "BasePlugin.prototype.get_setting = function(key, def) { if (typeof def === 'boolean') return lotus.get_bool(key, def); if (typeof def === 'number') return lotus.get_int(key, def); return lotus.get_setting(key, def === undefined ? '' : def); };\n"
            + "BasePlugin.prototype.set_setting = function(key, val, kw) {\n"
            + "  lotus.set_setting(key, val);\n"
            + "  if (kw && kw.__py_kw && kw.reload_settings && __rawLotus.reloadPluginSettings) { __rawLotus.reloadPluginSettings(); }\n"
            + "};\n"
            + "BasePlugin.prototype.hook_all_methods = function(cls, methodName, hookObj) {\n"
            + "  if (!cls || !methodName || !hookObj || !__rawLotus.registerMethodHook) return [];\n"
            + "  var clsName = typeof cls === 'string' ? cls : (cls.__java_class || (cls.getName ? String(cls.getName()) : ''));\n"
            + "  var beforeId = typeof hookObj.before_hooked_method === 'function' ? __lotus_reg_cb(hookObj.before_hooked_method, hookObj) : '';\n"
            + "  var afterId = typeof hookObj.after_hooked_method === 'function' ? __lotus_reg_cb(hookObj.after_hooked_method, hookObj) : '';\n"
            + "  var hid = String(__rawLotus.registerMethodHook(clsName, String(methodName), beforeId, afterId));\n"
            + "  return hid ? [hid] : [];\n"
            + "};\n"
            + "BasePlugin.prototype.hook_method = function(cls, methodName, hookObj) {\n"
            + "  var arr = this.hook_all_methods(cls, methodName, hookObj);\n"
            + "  return arr.length ? arr[0] : null;\n"
            + "};\n"
            + "BasePlugin.prototype.unhook_method = function(handle) {\n"
            + "  if (handle && __rawLotus.unregisterMethodHook) { __rawLotus.unregisterMethodHook(String(handle)); }\n"
            + "};\n"
            + "BasePlugin.prototype.log = function(msg) { lotus.log(msg); };\n"
            + "BasePlugin.prototype.toast = function(msg) { lotus.toast(msg); };\n"
            + "BasePlugin.prototype.show_info = function(msg) { BulletinHelper.show_info(msg); };\n"
            + "BasePlugin.prototype.show_success = function(msg) { BulletinHelper.show_success(msg); };\n"
            + "BasePlugin.prototype.show_error = function(msg) { BulletinHelper.show_error(msg); };\n"
            + "BasePlugin.prototype.show_alert = function() { var o = __py_kw_arg(arguments, ['title', 'message', 'ok_text', 'cancel_text', 'on_ok']); lotus.show_alert(o.title, o.message, o.ok_text, o.cancel_text, o.on_ok); };\n"
            + "BasePlugin.prototype.show_prompt = function() { var o = __py_kw_arg(arguments, ['title', 'hint', 'default', 'on_submit']); lotus.show_prompt(o.title, o.hint, o.default, o.on_submit); };\n"
            + "BasePlugin.prototype.show_sheet = function() { var o = __py_kw_arg(arguments, ['title', 'body', 'actions']); lotus.show_sheet(o.title, o.body, o.actions); };\n"
            + "BasePlugin.prototype.open_url = function(url) { lotus.open_url(url); };\n"
            + "BasePlugin.prototype.copy_text = function(txt) { lotus.copy(txt); };\n"
            + "BasePlugin.prototype.add_menu_item = function() {\n"
            + "  var arg0 = arguments[0];\n"
            + "  var o = (arg0 && typeof arg0 === 'object' && !arg0.__py_kw) ? arg0 : __py_kw_arg(arguments, ['menu_type', 'text', 'on_click', 'icon', 'subtext', 'item_id', 'color']);\n"
            + "  return lotus.add_menu_item(o, this);\n"
            + "};\n"
            + "BasePlugin.prototype.remove_menu_item = function(item_id) { lotus.remove_menu_item(item_id); };\n"
            + "BasePlugin.prototype.add_chat_button = function() {\n"
            + "  var arg0 = arguments[0];\n"
            + "  var o = (arg0 && typeof arg0 === 'object' && !arg0.__py_kw) ? arg0 : __py_kw_arg(arguments, ['text', 'on_click', 'icon', 'color', 'item_id']);\n"
            + "  return lotus.add_chat_button(o, this);\n"
            + "};\n"
            + "BasePlugin.prototype.get_current_chat = function() { return lotus.get_current_chat(); };\n"
            + "BasePlugin.prototype.get_draft = function() { return lotus.get_draft(); };\n"
            + "BasePlugin.prototype.set_draft = function(txt) { lotus.set_draft(txt); };\n"
            + "BasePlugin.prototype.append_draft = function(txt) { lotus.append_draft(txt); };\n"
            + "BasePlugin.prototype.send_message = function(a, b) { if (b === undefined) { send_message(a); } else { lotus.send_message(a, b); } };\n"
            + "BasePlugin.prototype.add_on_send_message_hook = function() {};\n"
            + "function __sendHook(fn, msg) {\n"
            + "  var params = {message:msg.text, peer:msg.dialogId, isCaption:msg.isCaption};\n"
            + "  if (msg.isCaption) params.caption = msg.text;\n"
            + "  var r = __withAccount(msg.account, function(){return fn(msg.account, params);});\n"
            + "  if (msg.isCaption && params.caption !== msg.text) {\n"
            + "    params.message = params.caption;\n"
            + "    if (r && r.action !== 'cancel') r.text = params.caption;\n"
            + "  }\n"
            + "  if (r && r.action) return r;\n"
            + "  if (params.message !== msg.text) return HookResult('modify', params);\n"
            + "}\n"
            + "function __py_register_class(inst) {\n"
            + "  var proto = Object.getPrototypeOf(inst);\n"
            + "  Object.getOwnPropertyNames(proto).forEach(function(k) {\n"
            + "    if (k !== 'constructor' && k !== '__py_init' && typeof proto[k] === 'function') {\n"
            + "      inst[k] = proto[k].bind(inst);\n"
            + "    }\n"
            + "  });\n"
            + "  var bridge = {};\n"
            + "  if (typeof inst.on_plugin_load === 'function') bridge.onLoad = function() { return inst.on_plugin_load(); };\n"
            + "  else if (typeof inst.on_load === 'function') bridge.onLoad = function() { return inst.on_load(); };\n"
            + "  if (typeof inst.on_plugin_unload === 'function') bridge.onUnload = function() { return inst.on_plugin_unload(); };\n"
            + "  else if (typeof inst.on_unload === 'function') bridge.onUnload = function() { return inst.on_unload(); };\n"
            + "  if (typeof inst.create_settings === 'function') bridge.settings = function() { return inst.create_settings(); };\n"
            + "  else if (typeof inst.settings === 'function') bridge.settings = function() { return inst.settings(); };\n"
            + "  if (typeof inst.on_command === 'function') bridge.onCommand = function(cmd) { return inst.on_command.length >= 2 ? inst.on_command(cmd.name, cmd.args, cmd) : inst.on_command(cmd); };\n"
            + "  if (typeof inst.on_send_message_hook === 'function') {\n"
            + "    bridge.onSendMessage = function(msg) {\n"
            + "      return __sendHook(inst.on_send_message_hook, msg);\n"
            + "    };\n"
            + "  } else if (typeof inst.on_send_message === 'function') {\n"
            + "    bridge.onSendMessage = function(msg) { return inst.on_send_message(msg); };\n"
            + "  }\n"
            + "  if (typeof inst.on_receive_message === 'function') bridge.onReceiveMessage = function(msg) { return inst.on_receive_message(msg); };\n"
            + "  if (typeof inst.on_message_menu === 'function') bridge.onMessageMenu = function(msg) { return inst.on_message_menu(msg); };\n"
            + "  if (typeof inst.on_message_menu_click === 'function') bridge.onMessageMenuClick = function(id, msg) { return inst.on_message_menu_click(id, msg); };\n"
            + "  if (typeof inst.on_settings_action === 'function') bridge.onSettingsAction = function(a) { return inst.on_settings_action(a); };\n"
            + "  var proto = Object.getPrototypeOf(inst);\n"
            + "  Object.getOwnPropertyNames(proto).forEach(function(k) { if (k !== 'constructor' && typeof inst[k] === 'function' && !bridge[k]) { bridge[k] = function() { return inst[k].apply(inst, arguments); }; } });\n"
            + "  registerPlugin(bridge);\n"
            + "}\n"
            + "function __py_register_functions(fns) {\n"
            + "  var bridge = {};\n"
            + "  if (fns.on_load) bridge.onLoad = fns.on_load;\n"
            + "  if (fns.on_unload) bridge.onUnload = fns.on_unload;\n"
            + "  if (fns.settings) bridge.settings = fns.settings;\n"
            + "  if (fns.on_command) bridge.onCommand = fns.on_command;\n"
            + "  if (fns.on_send_message_hook) {\n"
            + "    bridge.onSendMessage = function(msg) {\n"
            + "      return __sendHook(fns.on_send_message_hook, msg);\n"
            + "    };\n"
            + "  } else if (fns.on_send_message) {\n"
            + "    bridge.onSendMessage = fns.on_send_message;\n"
            + "  }\n"
            + "  if (fns.on_receive_message) bridge.onReceiveMessage = fns.on_receive_message;\n"
            + "  if (fns.on_message_menu) bridge.onMessageMenu = fns.on_message_menu;\n"
            + "  if (fns.on_message_menu_click) bridge.onMessageMenuClick = fns.on_message_menu_click;\n"
            + "  if (fns.on_settings_action) bridge.onSettingsAction = fns.on_settings_action;\n"
            + "  Object.keys(fns).forEach(function(k) { if (!bridge[k]) bridge[k] = fns[k]; });\n"
            + "  registerPlugin(bridge);\n"
            + "}\n";
}
