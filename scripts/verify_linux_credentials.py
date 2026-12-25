#!/usr/bin/env python3
"""Opt-in real Secret Service regression probe; never opens Metrolist or the user's keyring.

Compile desktop tests and supply their runtime classpath via --classpath-file.
Probes use synthetic credentials, including one JVM kept alive across a service restart.
"""

import argparse
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import select
import shutil
import signal
import subprocess
import sys
import tempfile
import time


UNLOCK_SCRIPT = """from gi.repository import Gio, GLib
connection = Gio.bus_get_sync(Gio.BusType.SESSION, None)
def call(interface, method, parameters):
    return connection.call_sync("org.freedesktop.secrets", "/org/freedesktop/secrets", interface, method,
                                parameters, None, Gio.DBusCallFlags.NONE, 5000, None)
session = call("org.freedesktop.Secret.Service", "OpenSession", GLib.Variant("(sv)", ("plain", GLib.Variant("s", "")))).unpack()[1]
call("org.gnome.keyring.InternalUnsupportedGuiltRiddenInterface", "UnlockWithMasterPassword",
     GLib.Variant("(o(oayays))", ("/org/freedesktop/secrets/collection/login", (session, [], list(b"fake-password"), "text/plain"))))
"""


def serve_secret_portal():
    from gi.repository import Gio, GLib
    connection = Gio.bus_get_sync(Gio.BusType.SESSION, None)
    interface = Gio.DBusNodeInfo.new_for_xml('''<node>
      <interface name="org.freedesktop.portal.Secret">
        <property name="version" type="u" access="read"/>
        <method name="RetrieveSecret">
          <arg name="fd" type="h" direction="in"/>
          <arg name="options" type="a{sv}" direction="in"/>
          <arg name="handle" type="o" direction="out"/>
        </method>
      </interface>
    </node>''').interfaces[0]

    def retrieve(connection, sender, path, interface, method, parameters, invocation):
        assert method == "RetrieveSecret"
        descriptor, options = parameters.unpack()
        fd = invocation.get_message().get_unix_fd_list().get(descriptor)
        try:
            os.write(fd, b"isolated-metrolist-portal-secret!".ljust(64, b"x"))
        finally:
            os.close(fd)
        handle = "/org/freedesktop/portal/desktop/request/" + sender[1:].replace(".", "_") + "/" + options["handle_token"]
        invocation.return_value(GLib.Variant("(o)", (handle,)))

        def respond():
            denied = (Path(os.environ["METROLIST_CREDENTIAL_TEST_ROOT"]) / "deny-portal").exists()
            connection.emit_signal(sender, handle, "org.freedesktop.portal.Request", "Response",
                                   GLib.Variant("(ua{sv})", (2 if denied else 0, {})))
            return False
        GLib.idle_add(respond)

    connection.register_object("/org/freedesktop/portal/desktop", interface, retrieve,
                               lambda *_: GLib.Variant("u", 1), None)
    connection.call_sync("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "RequestName",
                         GLib.Variant("(su)", ("org.freedesktop.portal.Desktop", 0)), None,
                         Gio.DBusCallFlags.NONE, 5000, None)
    print("READY", flush=True)
    GLib.MainLoop().run()


def serve_locked_keyring(root, empty):
    """Serves a locked keyring, optionally without an item and failing the first save. Its prompt ignores Dismiss, like providers that leave libsecret waiting forever."""
    from gi.repository import Gio, GLib
    connection = Gio.bus_get_sync(Gio.BusType.SESSION, None)
    interfaces = {interface.name.rsplit(".", 1)[1]: interface for interface in Gio.DBusNodeInfo.new_for_xml('''<node>
      <interface name="org.freedesktop.Secret.Service">
        <method name="OpenSession">
          <arg type="s" direction="in"/><arg type="v" direction="in"/>
          <arg type="v" direction="out"/><arg type="o" direction="out"/>
        </method>
        <method name="SearchItems">
          <arg type="a{ss}" direction="in"/><arg type="ao" direction="out"/><arg type="ao" direction="out"/>
        </method>
        <method name="Unlock">
          <arg type="ao" direction="in"/><arg type="ao" direction="out"/><arg type="o" direction="out"/>
        </method>
        <method name="GetSecrets">
          <arg type="ao" direction="in"/><arg type="o" direction="in"/><arg type="a{o(oayays)}" direction="out"/>
        </method>
        <method name="ReadAlias"><arg type="s" direction="in"/><arg type="o" direction="out"/></method>
        <property name="Collections" type="ao" access="read"/>
      </interface>
      <interface name="org.freedesktop.Secret.Collection">
        <method name="CreateItem">
          <arg type="a{sv}" direction="in"/><arg type="(oayays)" direction="in"/><arg type="b" direction="in"/>
          <arg type="o" direction="out"/><arg type="o" direction="out"/>
        </method>
        <property name="Items" type="ao" access="read"/>
        <property name="Label" type="s" access="read"/>
        <property name="Locked" type="b" access="read"/>
        <property name="Created" type="t" access="read"/>
        <property name="Modified" type="t" access="read"/>
      </interface>
      <interface name="org.freedesktop.Secret.Item">
        <property name="Locked" type="b" access="read"/>
        <property name="Attributes" type="a{ss}" access="read"/>
        <property name="Label" type="s" access="read"/>
        <property name="Created" type="t" access="read"/>
        <property name="Modified" type="t" access="read"/>
      </interface>
      <interface name="org.freedesktop.Secret.Prompt">
        <method name="Prompt"><arg type="s" direction="in"/></method>
        <method name="Dismiss"/>
        <signal name="Completed"><arg type="b"/><arg type="v"/></signal>
      </interface>
      <interface name="org.freedesktop.Secret.Session"><method name="Close"/></interface>
    </node>''').interfaces}
    service = "/org/freedesktop/secrets"
    collection, item, session = f"{service}/collection/login", f"{service}/collection/login/1", f"{service}/session/1"
    events = root / "prompt-events"
    events.touch()
    state = {"locked": True, "prompts": 0, "open": None, "failures": 1 if empty else 0,
             "secret": None if empty else b"innerTubeCookie=SAPISID=fake-cookie"}

    def call(connection, sender, path, interface, method, parameters, invocation):
        result = None
        if method == "OpenSession":
            if parameters.unpack()[0] != "plain":
                invocation.return_dbus_error("org.freedesktop.DBus.Error.NotSupported", "Only plain sessions")
                return
            result = GLib.Variant("(vo)", (GLib.Variant("s", ""), session))
        elif method == "SearchItems":
            items = [item] if state["secret"] else []
            result = GLib.Variant("(aoao)", ([], items) if state["locked"] else (items, []))
        elif method == "ReadAlias":
            result = GLib.Variant("(o)", (collection,))
        elif method == "CreateItem":
            if state["failures"]:
                state["failures"] -= 1
                invocation.return_dbus_error("org.freedesktop.DBus.Error.Failed", "Temporary failure")
                return
            state["secret"] = bytes(parameters.unpack()[1][2])
            result = GLib.Variant("(oo)", (item, "/"))
        elif method == "Unlock":
            state["prompts"] += 1
            prompt = f"{service}/prompt/{state['prompts']}"
            connection.register_object(prompt, interfaces["Prompt"], call, None, None)
            result = GLib.Variant("(aoo)", ([], prompt))
        elif method == "GetSecrets":
            secret = (session, [], list(state["secret"] or b""), "text/plain")
            result = GLib.Variant("(a{o(oayays)})", ({} if state["locked"] else {item: secret},))
        elif method in ("Prompt", "Dismiss"):
            with events.open("a") as log:
                log.write(method + "\n")
            if method == "Prompt":
                state["open"] = path
        invocation.return_value(result)

    def answer():
        if (root / "unlock-elsewhere").exists():
            state["locked"] = False
            (root / "unlock-elsewhere").unlink()
        for name in ("close-prompt", "answer-prompt"):
            if state["open"] and (root / name).exists():
                dismissed = name == "close-prompt"
                state["locked"] = dismissed
                (root / name).unlink()
                connection.emit_signal(
                    None, state["open"], "org.freedesktop.Secret.Prompt", "Completed",
                    GLib.Variant("(bv)", (dismissed, GLib.Variant("ao", [] if dismissed else [collection, item]))),
                )
                state["open"] = None
        return True

    def read(connection, sender, path, interface, name):
        return {
            "Collections": lambda: GLib.Variant("ao", [collection]),
            "Items": lambda: GLib.Variant("ao", [item] if state["secret"] else []),
            "Locked": lambda: GLib.Variant("b", state["locked"]),
            "Attributes": lambda: GLib.Variant("a{ss}", {}),
            "Label": lambda: GLib.Variant("s", "Metrolist"),
            "Created": lambda: GLib.Variant("t", 1),
            "Modified": lambda: GLib.Variant("t", 1),
        }[name]()

    for path, name in ((service, "Service"), (collection, "Collection"), (f"{service}/aliases/default", "Collection"),
                       (item, "Item"), (session, "Session")):
        connection.register_object(path, interfaces[name], call, read, None)
    connection.call_sync("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "RequestName",
                         GLib.Variant("(su)", ("org.freedesktop.secrets", 0)), None,
                         Gio.DBusCallFlags.NONE, 5000, None)
    GLib.timeout_add(20, answer)
    print("READY", flush=True)
    GLib.MainLoop().run()


def run_prompt_session(classpath, java, root, mode="keyring-prompt"):
    with subprocess.Popen([sys.executable, str(Path(__file__).resolve()), "--locked-keyring", mode],
                          stdout=subprocess.PIPE, text=True) as keyring:
        try:
            assert keyring.stdout.readline().strip() == "READY"
            subprocess.run([java, "-Djava.util.prefs.userRoot=" + str(root / "prefs"), "-cp", classpath,
                            "com.metrolist.shared.settings.LinuxSecretServiceProbe", mode],
                           env=dict(os.environ, SECRET_BACKEND="service"), check=True, timeout=45)
        finally:
            keyring.terminate()
            keyring.wait(timeout=5)
    print(f"PASS isolated {mode}: silent startup, unanswered, closed, requested again and unlocked")


def run_abandoned_prompt_session(classpath, java, root):
    run_prompt_session(classpath, java, root, "empty-keyring-abandoned-prompt")


def run_empty_prompt_session(classpath, java, root):
    run_prompt_session(classpath, java, root, "empty-keyring-prompt")


def run_portal_session(classpath, java, root):
    from gi.repository import Gio, GLib
    connection = Gio.bus_get_sync(Gio.BusType.SESSION, None)
    # libsecret uses the same portal-selection condition for Flatpak and Snap.
    env = dict(os.environ, SNAP_NAME="metrolist-credential-probe", SECRET_BACKEND="service")

    def probe(mode, *values):
        subprocess.run([java, "-Djava.util.prefs.userRoot=" + str(root / "prefs"), "-cp", classpath,
                        "com.metrolist.shared.settings.LinuxSecretServiceProbe", mode, *values],
                       env=env, check=True, timeout=45)

    with subprocess.Popen([sys.executable, str(Path(__file__).resolve()), "--secret-portal"],
                          stdout=subprocess.PIPE, text=True) as portal:
        try:
            assert portal.stdout.readline().strip() == "READY"
            os.kill(portal.pid, signal.SIGSTOP)
            stalled = subprocess.Popen(
                [java, "-Djava.util.prefs.userRoot=" + str(root / "prefs"), "-cp", classpath,
                 "com.metrolist.shared.settings.LinuxSecretServiceProbe", "portal-version-timeout"],
                env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True,
            )
            try:
                assert select.select([stalled.stdout], [], [], 5)[0], "Credential startup blocked on portal version discovery"
                assert stalled.stdout.readline().strip() == "PENDING portal-version-timeout"
                os.kill(portal.pid, signal.SIGCONT)
                stalled.stdin.write("portal-resumed\n")
                stalled.stdin.flush()
                assert stalled.stdout.readline().strip() == "PASS portal-version-timeout"
                assert stalled.wait(timeout=45) == 0
            finally:
                os.kill(portal.pid, signal.SIGCONT)
                if stalled.poll() is None:
                    stalled.kill()
                    stalled.wait(timeout=5)
                stalled.stdin.close()
                stalled.stdout.close()
            probe("cleared")
            probe("seed")
            probe("recovered", "innerTubeCookie=SAPISID=fake-cookie", "lastFmSession=fake-lastfm")
            denied = root / "deny-portal"
            denied.touch()
            probe("pending", "lyricsAiApiKey=fake-denied-portal")
            denied.unlink()
            probe("recovered", "innerTubeCookie=SAPISID=fake-cookie", "lyricsAiApiKey=fake-denied-portal")
            probe("duplicate-write", "fake-portal-update")
            probe("recovered", "lyricsDeepLApiKey=fake-portal-update")
            probe("portal-remove")
            probe("portal-removed")
            probe("interrupted-save")
            probe("recovered", "visitorData=visitor-before-halt", "lastFmSession=fake-lastfm")
            probe("clear-duplicates")
            probe("cleared")
            assert (root / "data/keyrings/default.keyring").is_file()
            present = connection.call_sync(
                "org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "NameHasOwner",
                GLib.Variant("(s)", ("org.freedesktop.secrets",)), None, Gio.DBusCallFlags.NONE, 5000, None,
            ).unpack()[0]
            assert not present, "The file backend must not require a host Secret Service"
        finally:
            portal.terminate()
            portal.wait(timeout=5)
    print("PASS isolated Secret portal: encrypted file backend, empty lookup, save, denial recovery, update, removal, clear, interrupted save and restarts without a host keyring")


def run_session(classpath, java, root):
    def run(*args, input=None, env=None):
        result = subprocess.run(args, input=input, text=True, env=env, timeout=45)
        if result.returncode:
            raise RuntimeError(f"Credential probe command failed ({result.returncode}): {args[0]}")
        return result

    def probe(mode, *values, env=None):
        run(java, "-Djava.util.prefs.userRoot=" + str(root / "prefs"), "-cp", classpath,
            "com.metrolist.shared.settings.LinuxSecretServiceProbe", mode, *values, env=env)

    def unlock():
        run("gnome-keyring-daemon", "--unlock", "--components=secrets", "--control-directory",
            str(root / "control"), input="fake-password")
        run("gnome-keyring-daemon", "--start", "--components=secrets", "--control-directory", str(root / "control"))
        run(sys.executable, str(root / "unlock-keyring.py"))

    def lock():
        run("dbus-send", "--session", "--print-reply", "--dest=org.freedesktop.secrets",
            "/org/freedesktop/secrets", "org.freedesktop.Secret.Service.Lock",
            "array:objpath:/org/freedesktop/secrets/collection/login")

    probe("pending", "lyricsAiApiKey=fake-late-service")
    probe("pending")
    unlock()
    probe("recovered", "lyricsAiApiKey=fake-late-service")
    probe("seed")
    with (root / "session-close.log").open("w+") as capture:
        monitor = subprocess.Popen(
            ["stdbuf", "-oL", "dbus-monitor", "--session", "--profile",
             "type='method_call',interface='org.freedesktop.Secret.Session',member='Close'"],
            stdout=capture, stderr=subprocess.DEVNULL,
        )
        try:
            probe("session-lifecycle")
        finally:
            monitor.terminate()
            monitor.wait(timeout=5)
        capture.seek(0)
        closed = sum(line.split()[-2:] == ["org.freedesktop.Secret.Session", "Close"] for line in capture)
        assert closed >= 8, "Repeated credential synchronization did not close its daemon sessions"
    probe("recovered", "innerTubeCookie=SAPISID=fake-cookie", "lastFmSession=fake-lastfm")

    from gi.repository import Gio, GLib
    connection = Gio.bus_get_sync(Gio.BusType.SESSION, None)
    restart = subprocess.Popen(
        [java, "-Djava.util.prefs.userRoot=" + str(root / "prefs"), "-cp", classpath,
         "com.metrolist.shared.settings.LinuxSecretServiceProbe", "service-restart"],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True,
    )
    try:
        assert restart.stdout.readline().strip() == "READY service-restart"
        pid = connection.call_sync(
            "org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "GetConnectionUnixProcessID",
            GLib.Variant("(s)", ("org.freedesktop.secrets",)), None, Gio.DBusCallFlags.NONE, 5000, None,
        ).unpack()[0]
        os.kill(pid, signal.SIGTERM)
        for _ in range(100):
            present = connection.call_sync(
                "org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "NameHasOwner",
                GLib.Variant("(s)", ("org.freedesktop.secrets",)), None, Gio.DBusCallFlags.NONE, 5000, None,
            ).unpack()[0]
            if not present:
                break
            time.sleep(0.02)
        assert not present
        restart.stdin.write("service-stopped\n")
        restart.stdin.flush()
        assert restart.stdout.readline().strip() == "PENDING service-restart"
        probe("pending")
        unlock()
        restart.stdin.write("service-restarted\n")
        restart.stdin.flush()
        assert restart.stdout.readline().strip() == "PASS service-restart"
        assert restart.wait(timeout=45) == 0
    finally:
        if restart.poll() is None:
            restart.kill()
            restart.wait(timeout=5)
        restart.stdin.close()
        restart.stdout.close()
    probe("recovered", "innerTubeCookie=SAPISID=fake-cookie", "lastFmSession=lastfm-while-service-absent")

    lock()
    pid = connection.call_sync(
        "org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "GetConnectionUnixProcessID",
        GLib.Variant("(s)", ("org.freedesktop.secrets",)), None, Gio.DBusCallFlags.NONE, 5000, None,
    ).unpack()[0]
    os.kill(pid, signal.SIGSTOP)
    try:
        probe("native-timeout")
    finally:
        os.kill(pid, signal.SIGCONT)
    probe("pending", "visitorData=visitor-while-locked")
    probe("pending")
    unlock()
    probe("recovered", "innerTubeCookie=SAPISID=fake-cookie", "visitorData=visitor-while-locked",
          "lastFmSession=lastfm-while-service-absent", "discordAccessToken=fake-discord")

    empty_path = root / "without-secret-tool"
    empty_path.mkdir()
    missing_env = dict(os.environ, PATH=str(empty_path))
    probe("pending", "lyricsDeepLApiKey=fake-missing-tool", env=missing_env)
    probe("pending", env=missing_env)
    probe("tool-recovery", env=missing_env)
    probe("recovered", "innerTubeCookie=SAPISID=fake-cookie", "lyricsDeepLApiKey=fake-tool-recovery",
          "lastFmSession=lastfm-while-service-absent")

    lock()
    probe("race")
    probe("recovered", "innerTubeCookie=SAPISID=last-login", "innerTubeAuthUser=2",
          "visitorData=last-visitor", "lastFmSession=lastfm-while-service-absent", "discordAccessToken=fake-discord")
    probe("large-write")  # The native writer must store more than secret-tool's 8192-byte stdin limit.
    probe("large-restart")
    probe("interrupted-save")
    probe("recovered", "innerTubeCookie=SAPISID=last-login", "visitorData=visitor-before-halt",
          "lastFmSession=lastfm-while-service-absent", "discordAccessToken=fake-discord")

    session = connection.call_sync(
        "org.freedesktop.secrets", "/org/freedesktop/secrets", "org.freedesktop.Secret.Service", "OpenSession",
        GLib.Variant("(sv)", ("plain", GLib.Variant("s", ""))), None, Gio.DBusCallFlags.NONE, 5000, None,
    ).unpack()[1]
    collection = connection.call_sync(
        "org.freedesktop.secrets", "/org/freedesktop/secrets",
        "org.gnome.keyring.InternalUnsupportedGuiltRiddenInterface", "CreateWithMasterPassword",
        GLib.Variant("(a{sv}(oayays))", (
            {"org.freedesktop.Secret.Collection.Label": GLib.Variant("s", "Default keyring")},
            (session, [], list(b"fake-password"), "text/plain"),
        )), None, Gio.DBusCallFlags.NONE, 5000, None,
    ).unpack()[0]
    connection.call_sync(
        "org.freedesktop.secrets", "/org/freedesktop/secrets", "org.freedesktop.Secret.Service", "SetAlias",
        GLib.Variant("(so)", ("default", collection)), None, Gio.DBusCallFlags.NONE, 5000, None,
    )
    run("secret-tool", "store", "--label=Metrolist Desktop Secrets", "service", "com.metrolist.desktop",
        "schema", "metrolist-settings", "account", "desktop-secrets", input="#Metrolist desktop secrets")
    probe("duplicate-keyrings")
    probe("recovered", "innerTubeCookie=SAPISID=last-login", "lyricsDeepLApiKey=fake-duplicate-keyrings",
          "lastFmSession=lastfm-while-service-absent", "discordAccessToken=fake-discord")
    run("secret-tool", "store", "--label=Metrolist Desktop Secrets", "service", "com.metrolist.desktop",
        "schema", "metrolist-settings", "account", "desktop-secrets", input="innerTubeCookie=SAPISID=stale-duplicate")
    probe("clear-duplicates")
    probe("cleared")

    run("secret-tool", "clear", "service", "com.metrolist.desktop", "schema", "metrolist-settings",
        "account", "desktop-secrets")
    run("secret-tool", "store", "--label=Metrolist Desktop Secrets", "service", "com.metrolist.desktop",
        "schema", "metrolist-settings", "account", "desktop-secrets", input="#Metrolist desktop secrets")
    lock()
    probe("default-keyring")
    probe("recovered", "lyricsDeepLApiKey=fake-default-keyring")

    def call(path, interface, method, parameters):
        return connection.call_sync(
            "org.freedesktop.secrets", path, interface, method, parameters,
            None, Gio.DBusCallFlags.NONE, 5000, None,
        ).unpack()

    def get_secret(path):
        return call(path, "org.freedesktop.Secret.Item", "GetSecret", GLib.Variant("(o)", (session,)))[0]

    def set_secret(path, secret):
        call(path, "org.freedesktop.Secret.Item", "SetSecret", GLib.Variant("((oayays))", (secret,)))

    def item_property(path, name):
        return call(path, "org.freedesktop.DBus.Properties", "Get",
                    GLib.Variant("(ss)", ("org.freedesktop.Secret.Item", name)))[0]

    def touch_secret(path):
        # GNOME Keyring does not advance Modified for an identical payload.
        secret = get_secret(path)
        changed = (session, [], list(bytes(secret[2]) + b"\n#advance-modified"), "text/plain")
        set_secret(path, changed)
        set_secret(path, secret)

    unlock()
    attributes = {"service": "com.metrolist.desktop", "schema": "metrolist-settings", "account": "desktop-secrets"}
    stale = b"innerTubeCookie=SAPISID=locked-duplicate\nlastFmSession=locked-lastfm"
    login_item, prompt = call(
        "/org/freedesktop/secrets/collection/login", "org.freedesktop.Secret.Collection", "CreateItem",
        GLib.Variant("(a{sv}(oayays)b)", (
            {"org.freedesktop.Secret.Item.Label": GLib.Variant("s", "Stale duplicate"),
             "org.freedesktop.Secret.Item.Attributes": GLib.Variant("a{ss}", attributes)},
            (session, [], list(stale), "text/plain"), False,
        )),
    )
    assert prompt == "/"
    unlocked, locked = call("/org/freedesktop/secrets", "org.freedesktop.Secret.Service", "SearchItems",
                            GLib.Variant("(a{ss})", (attributes,)))
    assert not locked and len(unlocked) == 2
    default_item = next(path for path in unlocked if path != login_item)
    touch_secret(login_item)
    time.sleep(1.1)  # Secret Service timestamps have one-second resolution.
    touch_secret(default_item)
    login_modified = item_property(login_item, "Modified")
    default_modified = item_property(default_item, "Modified")
    assert 0 < login_modified < default_modified, (login_modified, default_modified)
    lock()
    assert item_property(login_item, "Locked")
    assert item_property(login_item, "Modified") == login_modified
    probe("recovered", "lyricsDeepLApiKey=fake-default-keyring")
    probe("duplicate-write", "fake-locked-duplicate")
    probe("recovered", "lyricsDeepLApiKey=fake-locked-duplicate")
    assert call("/org/freedesktop/secrets/collection/login", "org.freedesktop.DBus.Properties", "Get",
                GLib.Variant("(ss)", ("org.freedesktop.Secret.Collection", "Locked")))[0]
    unlock()
    assert bytes(get_secret(login_item)[2]) == stale
    saved = get_secret(default_item)

    header = (session, [], list(b"#Metrolist desktop secrets\n"), "text/plain")
    set_secret(default_item, header)
    lock()
    probe("unreadable-duplicates")
    probe("unreadable-duplicates")
    unlock()
    assert get_secret(default_item) == header
    assert bytes(get_secret(login_item)[2]) == stale
    probe("recovered", "innerTubeCookie=SAPISID=locked-duplicate", "lastFmSession=locked-lastfm",
          "visitorData=visitor-while-unreadable")
    assert get_secret(default_item) == header

    set_secret(default_item, saved)
    current_login = get_secret(login_item)
    time.sleep(1.1)
    touch_secret(login_item)
    login_modified = item_property(login_item, "Modified")
    assert login_modified > item_property(default_item, "Modified")
    lock()
    assert item_property(login_item, "Locked")
    assert item_property(login_item, "Modified") == login_modified
    probe("unreadable-duplicates")
    probe("unreadable-duplicates")
    unlock()
    assert get_secret(default_item) == saved
    assert get_secret(login_item) == current_login
    probe("recovered", "innerTubeCookie=SAPISID=locked-duplicate", "lastFmSession=locked-lastfm",
          "visitorData=visitor-while-unreadable")
    assert get_secret(default_item) == saved

    malformed = (session, [], list(b"innerTubeCookie=\\uXYZW"), "text/plain")
    set_secret(login_item, malformed)
    probe("recovered", "lyricsDeepLApiKey=fake-locked-duplicate")
    probe("duplicate-write", "fake-malformed-duplicate")
    probe("recovered", "lyricsDeepLApiKey=fake-malformed-duplicate")
    assert get_secret(login_item) == malformed

    saved = get_secret(default_item)
    set_secret(default_item, malformed)
    probe("unreadable-duplicates")
    assert get_secret(default_item) == malformed
    assert get_secret(login_item) == malformed
    set_secret(default_item, saved)
    probe("recovered", "lyricsDeepLApiKey=fake-malformed-duplicate", "visitorData=visitor-while-unreadable")
    assert get_secret(login_item) == malformed
    print("PASS isolated Secret Service: late startup, locked startup, missing tool, concurrent login, large writes, interrupted save, duplicate keyrings, older and newer locked duplicates, header-only default with populated locked Login, malformed duplicates, unreadable writes, default collection, and restarts")


SESSIONS = {"service": run_session, "portal": run_portal_session, "prompt": run_prompt_session,
            "empty-prompt": run_empty_prompt_session, "abandoned-prompt": run_abandoned_prompt_session}


def run_isolated(session, classpath_file, java):
    with tempfile.TemporaryDirectory(prefix="metrolist-credential-verification-") as directory:
        root = Path(directory)
        (root / "run").mkdir(mode=0o700)
        (root / "unlock-keyring.py").write_text(UNLOCK_SCRIPT)
        config = root / "bus.conf"
        config.write_text(
            '<busconfig><type>session</type><listen>unix:tmpdir=' + directory + '</listen>'
            '<auth>EXTERNAL</auth><policy context="default"><allow send_destination="*"/>'
            '<allow receive_sender="*"/><allow own="*"/></policy></busconfig>'
        )
        env = dict(os.environ, HOME=directory, XDG_CONFIG_HOME=str(root / "config"),
                   XDG_DATA_HOME=str(root / "data"), XDG_STATE_HOME=str(root / "state"),
                   XDG_RUNTIME_DIR=str(root / "run"), GNOME_KEYRING_CONTROL=str(root / "control"),
                   METROLIST_CREDENTIAL_TEST_ROOT=directory, METROLIST_CREDENTIAL_TEST_SECRET_TOOL=shutil.which("secret-tool"),
                   DISPLAY="", WAYLAND_DISPLAY="")
        return subprocess.run(
            ["dbus-run-session", "--config-file=" + str(config), "--", sys.executable,
             str(Path(__file__).resolve()), "--classpath-file", str(classpath_file),
             "--java", java, "--inside-session", session],
            env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=240,
        )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--classpath-file", type=Path)
    parser.add_argument("--java", default=shutil.which("java"))
    parser.add_argument("--inside-session", choices=SESSIONS, help=argparse.SUPPRESS)
    parser.add_argument("--secret-portal", action="store_true", help=argparse.SUPPRESS)
    parser.add_argument("--locked-keyring", help=argparse.SUPPRESS)
    args = parser.parse_args()
    if args.secret_portal:
        serve_secret_portal()
        return
    if args.locked_keyring:
        serve_locked_keyring(Path(os.environ["METROLIST_CREDENTIAL_TEST_ROOT"]), args.locked_keyring != "keyring-prompt")
        return
    if args.classpath_file is None:
        parser.error("--classpath-file is required")
    classpath_file = args.classpath_file.resolve()
    java = str(Path(args.java).resolve())
    if args.inside_session:
        root = Path(os.environ["METROLIST_CREDENTIAL_TEST_ROOT"])
        assert Path(os.environ["HOME"]) == root
        SESSIONS[args.inside_session](classpath_file.read_text().strip(), java, root)
        return

    with ThreadPoolExecutor() as executor:
        runs = {session: executor.submit(run_isolated, session, classpath_file, java) for session in SESSIONS}
    failed = []
    for session, run in runs.items():
        try:
            result = run.result()
            output, passed = result.stdout, result.returncode == 0
        except subprocess.TimeoutExpired as error:
            # The exception holds bytes even when the process runs in text mode.
            output, passed = (error.output or b"").decode(errors="replace"), False
        print(output, end="")
        if not passed:
            failed.append(session)
    if failed:
        sys.exit("FAILED: " + ", ".join(failed))


if __name__ == "__main__":
    main()
