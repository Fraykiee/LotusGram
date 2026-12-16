package org.telegram.utils.lotus.plugins;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Scriptable;

public class LotusPythonTranspilerTest {
    @Test
    public void translatesGeneratorsAndFilteredListsInRhino() {
        String source = "words = ['a', 'three', 'ab']\n"
                + "keys = ['a', 'b']\n"
                + "d = {'b': 1}\n"
                + "longest = max(len(x) for x in words)\n"
                + "found = any(k in d for k in keys)\n"
                + "sizes = [len(x) for x in words if len(x) > 1]\n";
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            cx.setLanguageVersion(Context.VERSION_ES6);
            Scriptable scope = cx.initStandardObjects();
            String script = "var __rawLotus = {}, __jsLotus = {}; function registerPlugin(p) {}\n"
                    + LotusPythonTranspiler.transpile(source)
                    + "\nJSON.stringify([longest, found, sizes]);";
            assertEquals("[5,true,[5,2]]", Context.toString(cx.evaluateString(scope, script, "test.plugin", 1, null)));
        } finally {
            Context.exit();
        }
    }

    @Test
    public void exteraClassCanModifyAndStopOutgoingPipeline() {
        String source = "from base_plugin import BasePlugin, HookResult, HookStrategy\n"
                + "from client_utils import send_text as send\n"
                + "class Echo(BasePlugin):\n"
                + "    def on_plugin_load(self):\n"
                + "        self.add_on_send_message_hook()\n"
                + "    def on_send_message_hook(self, account, params):\n"
                + "        if params.message.startswith('.echo '):\n"
                + "            params.message = params.message[6:]\n"
                + "            return HookResult(strategy=HookStrategy.MODIFY_FINAL, params=params)\n"
                + "        return HookResult()\n";
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            cx.setLanguageVersion(Context.VERSION_ES6);
            Scriptable scope = cx.initStandardObjects();
            String script = "var __rawLotus = {}, __jsLotus = {}, plugin; function registerPlugin(p) {plugin=p;}\n"
                    + LotusPythonTranspiler.transpile(source)
                    + "\nplugin.onLoad(); var r = plugin.onSendMessage({account:0,dialogId:7,text:'.echo hello'});"
                    + "r.action + '/' + r.text + '/' + plugin.onSendMessage({account:0,text:'ignored'}).action;";
            assertEquals("modify_final/hello/pass", Context.toString(cx.evaluateString(scope, script, "echo.plugin", 1, null)));
        } finally {
            Context.exit();
        }
    }

    @Test
    public void reportsBlockedImportsAtSourceLine() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> LotusPythonTranspiler.transpile("# plugin\nfrom android.os import Build\n"));
        assertTrue(error.getMessage().contains("line 2"));
        assertTrue(error.getMessage().contains("device_info"));
    }
}
