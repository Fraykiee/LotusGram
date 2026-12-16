package org.telegram.utils.lotus.plugins;

import org.json.JSONArray;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Scriptable;
import java.nio.charset.StandardCharsets;

/** One QuickJS runtime per plugin. Rhino objects only adapt the existing SDK and hook contracts. */
final class LotusQuickJs extends LotusGuest {
    private long handle;
    private boolean running;
    private boolean disposed;

    private native long create();
    private native void dispose(long ptr);
    private native byte[] run(long ptr, int mode, byte[] input, long budgetMs);

    private static final String BOOT = """
        var module = {exports:{}}, exports = module.exports, __plugin, __rawLotus = Object.create(null);
        function registerPlugin(plugin) { __plugin = plugin; }
        function __install(names) {
          for (const name of names) {
            __rawLotus[name] = (...args) => {
              const reply = JSON.parse(__hostCall(JSON.stringify([name,args])));
              if (reply.error) throw new Error(reply.error);
              return reply.value;
            };
          }
        }
        function __dispatch(json) {
          const [name, args] = JSON.parse(json);
          const plugin = __plugin || module.exports;
          if (name === '@hooks') {
            const names = Object.getOwnPropertyNames(plugin).filter(k => typeof plugin[k] === 'function');
            if (!names.length) throw new Error('Expected registerPlugin({...}) or module.exports with plugin hooks');
            return JSON.stringify(names);
          }
          let result;
          if (name === '@callback') result = __lotus_invoke_cb(...args);
          else {
            const fn = plugin[name];
            if (name === 'onCommand' && fn.length >= 2) {
              const cmd = args[0];
              result = fn.call(plugin, cmd.name, cmd.args, cmd);
            } else result = fn.apply(plugin, args);
          }
          if (result && typeof result.then === 'function') {
            result.catch(error => lotus.errorLog(String(error.stack || error)));
            if (['onCommand','onSendMessage','settings','onMessageMenu'].includes(name))
              throw new Error(name + ' requires a synchronous return value');
            return 'null';
          }
          return JSON.stringify(result === undefined ? null : result);
        }
        """;

    LotusQuickJs(Scriptable scope, Scriptable raw) {
        super(scope, raw);
        handle = create();
        if (handle == 0) throw new IllegalStateException("Cannot allocate QuickJS runtime");
    }

    Scriptable load(Context cx, String prelude, String source) {
        execute(0, BOOT + "\n__install(" + new JSONArray(methods.keySet()) + ");\n" + prelude);
        execute(1, source);
        return bind(cx);
    }

    @Override String invoke(String input) {
        return execute(2, input);
    }

    private synchronized String execute(int mode, String input) {
        if (disposed || running) throw new IllegalStateException("Inactive or reentrant QuickJS call");
        long budget = LotusPluginEngine.remainingBudget();
        running = true;
        try {
            byte[] answer = run(handle, mode, input.getBytes(StandardCharsets.UTF_8), budget);
            if (answer == null) throw new IllegalStateException("QuickJS memory or payload limit");
            String result = new String(answer, StandardCharsets.UTF_8);
            if (result.startsWith("#")) throw new LotusPluginEngine.PluginTimeoutError(budget);
            if (result.startsWith("!")) throw new IllegalArgumentException(result.substring(1));
            return result;
        } finally {
            running = false;
            if (disposed) close();
        }
    }

    @Override public synchronized void close() {
        disposed = true;
        if (!running && handle != 0) {
            dispose(handle);
            handle = 0;
        }
    }
}
