package org.telegram.utils.lotus.plugins;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import org.mozilla.javascript.Scriptable;
import org.telegram.messenger.ApplicationLoader;

import java.nio.charset.StandardCharsets;

/** Trusted, explicitly approved code only. CPython shares app privileges. */
public final class LotusCPython extends LotusGuest {
    private PyObject instance;

    LotusCPython(Scriptable scope, Scriptable raw) {
        super(scope, raw);
    }

    private static synchronized Python python() {
        if (!Python.isStarted()) Python.start(new AndroidPlatform(ApplicationLoader.applicationContext));
        return Python.getInstance();
    }

    public String request(String json) {
        return new String(sdk(json.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
    }

    void start(String id, String source) {
        PyObject module = python().getModule("lotus_runtime");
        instance = module.callAttr("Guest", this, id);
        instance.callAttr("load", source, 1500);
    }

    @Override synchronized String invoke(String input) {
        if (instance == null) throw new IllegalStateException("Python plugin unloaded");
        try (PyObject reply = instance.callAttr("invoke", input, LotusPluginEngine.remainingBudget())) {
            return reply.toJava(String.class);
        }
    }

    @Override public synchronized void close() {
        if (instance == null) return;
        try (PyObject old = instance) {
            instance = null;
            old.callAttr("release");
        } catch (RuntimeException error) {
            org.telegram.messenger.FileLog.e(error);
        }
    }
}
