package org.telegram.utils.lotus.plugins;

import org.json.JSONArray;
import org.mozilla.javascript.BaseFunction;
import org.mozilla.javascript.Callable;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.NativeJSON;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.Undefined;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Data-only adapter for the existing plugin SDK and hook dispatcher. */
abstract class LotusGuest implements AutoCloseable {
    private final Scriptable scope;
    private final Scriptable raw;
    final Map<String, Callable> methods = new HashMap<>();

    LotusGuest(Scriptable scope, Scriptable raw) {
        this.scope = scope;
        this.raw = raw;
        for (Object id : raw.getIds()) {
            String name = id.toString();
            Object value = raw.get(name, raw);
            if (value instanceof Callable && !name.equals("registerMethodHook") && !name.equals("unregisterMethodHook")) {
                methods.put(name, (Callable)value);
            }
        }
    }

    abstract String invoke(String input);
    @Override public abstract void close();

    final Scriptable bind(Context cx) {
        Scriptable hooks = cx.newObject(scope);
        try {
            JSONArray names = new JSONArray(invoke("[\"@hooks\",[]]"));
            for (int i = 0; i < names.length(); i++) {
                String name = names.getString(i);
                if (name.startsWith("@") || name.equals("__proto__")) continue;
                hooks.put(name, hooks, adapter(name));
            }
        } catch (org.json.JSONException e) {
            throw new IllegalArgumentException("Invalid hook list", e);
        }
        scope.put("__lotus_invoke_cb", scope, adapter("@callback"));
        return hooks;
    }

    private BaseFunction adapter(String name) {
        return new BaseFunction() {
            @Override
            public Object call(Context cx, Scriptable parent, Scriptable self, Object[] args) {
                Scriptable request = cx.newArray(scope, new Object[]{name, cx.newArray(scope, args)});
                String input = NativeJSON.stringify(cx, scope, request, null, null).toString();
                return parse(cx, invoke(input));
            }
        };
    }

    private Object parse(Context cx, String json) {
        return ScriptableObject.callMethod(cx, (Scriptable)scope.get("JSON", scope), "parse", new Object[]{json});
    }

    // Only previously registered SDK functions are callable. Arguments and results use JSON.
    public final byte[] sdk(byte[] data) {
        Context cx = Context.getCurrentContext();
        try {
            Scriptable request = (Scriptable)parse(cx, new String(data, StandardCharsets.UTF_8));
            String name = Context.toString(request.get(0, request));
            Callable method = methods.get(name);
            if (method == null) throw new IllegalArgumentException("Unknown SDK method " + name);
            Object[] args = cx.getElements((Scriptable)request.get(1, request));
            Object value = method.call(cx, scope, raw, args);
            if (value == Undefined.instance) return "{}".getBytes(StandardCharsets.UTF_8);
            return encode(cx, "value", value);
        } catch (RuntimeException error) {
            return encode(cx, "error", error.toString());
        }
    }

    private byte[] encode(Context cx, String key, Object value) {
        Scriptable result = cx.newObject(scope);
        result.put(key, result, value);
        return NativeJSON.stringify(cx, scope, result, null, null).toString().getBytes(StandardCharsets.UTF_8);
    }

}
