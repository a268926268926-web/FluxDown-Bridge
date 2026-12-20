#!/usr/bin/env python3
"""Drive an installed, unlocked FluxDown Bridge on an explicitly selected emulator."""

import argparse
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.galbrena.fluxdownbridge"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--port", type=int, default=5037)
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial) or not 1 <= args.port <= 65535:
        parser.error("expected an emulator-<number> serial and a valid ADB server port")
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    adb = Path(sdk) / "platform-tools/adb" if sdk else "adb"

    def run(*command):
        return subprocess.check_output(
            [adb, "-P", str(args.port), "-s", args.serial, *command], timeout=25
        ).strip()

    if run("shell", "getprop", "ro.kernel.qemu") != b"1":
        parser.error("refusing to drive a physical device")

    def screen():
        # Keep the dump in memory. Neither errors nor test output may include app data.
        raw = run("exec-out", "uiautomator", "dump", "/dev/tty")
        xml = re.search(rb"<hierarchy\b.*?</hierarchy>", raw, re.DOTALL)
        if not xml:
            raise RuntimeError("UIAutomator returned no hierarchy")
        return [n for n in ET.fromstring(xml[0]).iter("node") if n.get("package") == PACKAGE]

    def find(nodes, label, attr="text"):
        return next((n for n in nodes if label in n.get(attr, "").splitlines()), None)

    def page(title, marker):
        # A Home action can have the destination's title, so check the body too.
        deadline = time.monotonic() + 8
        while time.monotonic() < deadline:
            nodes = screen()
            if find(nodes, title) is not None and find(nodes, marker) is not None:
                print("PASS", title, flush=True)
                return nodes
        raise AssertionError(f"Expected {title} with {marker}")

    def tap(nodes, text, attr="text"):
        node = find(nodes, text, attr)
        if node is None or node.get("enabled") != "true":
            raise AssertionError(f"No enabled control: {text}")
        x, y, right, bottom = map(int, re.findall(r"-?\d+", node.get("bounds")))
        run("shell", "input", "tap", str((x + right) // 2), str((y + bottom) // 2))

    def back():
        run("shell", "input", "keyevent", "KEYCODE_BACK")

    def home():
        return page("FluxDown Bridge", "服务器地址")

    def settings():
        return page("设置", "开机恢复")

    run("shell", "am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    tap(home(), "设置", "content-desc")
    tap(settings(), "使用帮助")
    tap(page("使用帮助", "连接浏览器扩展"), "返回", "content-desc")
    settings()
    back()
    tap(home(), "设置", "content-desc")
    tap(settings(), "服务通知")
    page("服务通知", "静默通知")
    back()
    tap(settings(), "返回", "content-desc")
    tap(home(), "连接自检")
    tap(page("连接自检", "运行自检"), "返回", "content-desc")
    tap(home(), "活动记录")
    page("活动记录", "清空记录")
    back()
    home()
    back()
    if screen():
        raise AssertionError("Root Back did not exit the app")
    print("PASS root Back")


if __name__ == "__main__":
    main()
