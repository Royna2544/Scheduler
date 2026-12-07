"""Check the installed Scheduler app's day/night rendering on an Android emulator."""

import argparse
from io import BytesIO
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

from PIL import Image


def device_serial(requested):
    devices = subprocess.check_output(["adb", "devices"], text=True)
    emulators = re.findall(r"^(emulator-\d+)\s+device$", devices, re.MULTILINE)
    if requested in emulators:
        return requested
    if requested is None and len(emulators) == 1:
        return emulators[0]
    raise RuntimeError(f"Select one connected emulator with --serial. Found {emulators}")


def bounds(node):
    return tuple(map(int, re.findall(r"\d+", node.get("bounds"))))


class Device:
    def __init__(self, serial, output):
        self.serial = serial
        self.output = output
        if output:
            output.mkdir(parents=True, exist_ok=True)

    def adb(self, *args):
        return subprocess.check_output(["adb", "-s", self.serial, *map(str, args)], timeout=40)

    def tree(self):
        dump = self.adb("exec-out", "uiautomator", "dump", "/dev/tty")
        start, end = dump.find(b"<?xml"), dump.rfind(b"</hierarchy>")
        if start >= 0 and end > start:
            return ET.fromstring(dump[start:end + len(b"</hierarchy>")])
        return ET.Element("hierarchy")  # The activity can be recreating after a mode change.

    def wait(self, value, attribute=None):
        deadline = time.monotonic() + 22
        while time.monotonic() < deadline:
            for node in self.tree().iter("node"):
                fields = (attribute,) if attribute else ("text", "content-desc")
                if any(node.get(key) == value for key in fields):
                    return node
            time.sleep(0.25)
        raise AssertionError(f"Missing on screen: {value}")

    def tap_tab(self, label):
        tree = self.tree()
        parents = {child: parent for parent in tree.iter() for child in parent}
        node = next((n for n in tree.iter("node") if n.get("text") == label or n.get("content-desc") == label), None)
        if node is None:
            raise AssertionError(f"Missing navigation item: {label}")
        # Compose can expose the text and the tab's hit target as separate nodes.
        while node is not None and node.get("clickable") != "true":
            node = parents.get(node)
        if node is None:
            raise AssertionError(f"No clickable navigation item for {label}")
        print(f"Tapping {label!r} at tab bounds {node.get('bounds')}", flush=True)
        self.tap(node)

    def report_failure(self):
        tree = self.tree()
        labels = [(node.get("text") or node.get("content-desc"), node.get("bounds"))
                  for node in tree.iter("node") if node.get("text") or node.get("content-desc")]
        print("Visible elements:", labels, flush=True)
        print("Activity:", self.adb("shell", "dumpsys", "activity", "activities").decode(errors="replace")
              .split("mResumedActivity:")[-1].splitlines()[0], flush=True)
        errors = self.adb("logcat", "-d", "-b", "crash", "-t", "100").decode(errors="replace")
        print("Crash buffer:", errors, flush=True)
        if self.output:
            self.image("failure")
            ET.ElementTree(tree).write(self.output / "failure.xml", encoding="utf-8")

    def tap(self, node):
        left, top, right, bottom = bounds(node)
        self.adb("shell", "input", "tap", (left + right) // 2, (top + bottom) // 2)

    def image(self, name):
        image = Image.open(BytesIO(self.adb("exec-out", "screencap", "-p"))).convert("RGB")
        if self.output:
            image.save(self.output / (name + ".png"))
        return image


def luminance(rgb):
    channels = [v / 255 for v in rgb]
    r, g, b = [v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4 for v in channels]
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def check_surface(rgb, dark, label):
    value = luminance(rgb)
    if (dark and value > 0.15) or (not dark and value < 0.65):
        raise AssertionError(f"{label}: expected a {'dark' if dark else 'light'} surface, got {rgb}")


def check_label(image, node, dark, label):
    # Compare the actual glyph pixels with the surface underneath this accessibility node.
    region = image.crop(bounds(node))
    if not region.width or not region.height:
        raise AssertionError(f"{label}: element has no visible area")
    colors = region.getcolors(region.width * region.height)
    bg = max(colors)[1]
    check_surface(bg, dark, label)
    bg_luma = luminance(bg)
    legible = 0
    for count, color in colors:
        light, shadow = sorted((luminance(color), bg_luma), reverse=True)
        if (light + 0.05) / (shadow + 0.05) >= 4.5:
            legible += count
    if legible < 8:
        raise AssertionError(f"{label}: too few visible text pixels with 4.5:1 contrast on {bg}")


def check_settings(device, dark):
    title = device.wait("설정", "text")
    device.wait("뒤로")
    image = device.image("settings-" + ("dark" if dark else "light"))
    check_label(image, title, dark, "settings title")
    w, h = image.size
    # Sample the gaps outside the cards and around the system bars. Their background
    # must follow the theme even where the content uses safe-drawing padding.
    for x, y in [(0.006, 0.3), (0.994, 0.3), (0.006, 0.68), (0.994, 0.68)]:
        check_surface(image.getpixel((int(w * x), int(h * y))), dark, f"settings edge ({x}, {y})")
    for bar, y in [("status", 0.01), ("navigation", 0.99)]:
        # A system scrim can darken the light three-button navigation bar.
        if bar == "navigation" and not dark:
            continue
        # Use the dominant color across the bar so icons cannot affect the sample.
        stripe = image.crop((w // 5, int(h * y), w * 4 // 5, int(h * y) + 1))
        check_surface(max(stripe.getcolors(stripe.width))[1], dark, f"settings {bar} bar")


def show_time_picker(device):
    for _ in range(5):
        nodes = device.tree()
        clock = next((n for n in nodes.iter("node") if re.fullmatch(r"\d\d:\d\d", n.get("text", ""))), None)
        if clock is not None:
            device.tap(clock)
            return
        left, top, right, bottom = bounds(next(nodes.iter("node")))
        mid, height = (left + right) // 2, bottom - top
        device.adb("shell", "input", "swipe", mid, top + height * 3 // 4, mid, top + height // 3, 350)
    raise AssertionError("No shift time was available in Settings")


def test_appearance(device):
    device.adb("shell", "cmd", "uimode", "night", "yes")
    device.adb("shell", "am", "start", "-S", "-W", "-n", "com.royna.sched/.MainActivity")
    home = device.wait("근무표", "text")
    check_label(device.image("home-dark"), home, True, "home title")

    device.tap_tab("달력")
    device.wait("이전 달")
    weekday = device.wait("금", "text")
    check_label(device.image("calendar-dark"), weekday, True, "calendar weekday")

    device.tap(device.wait("설정", "content-desc"))
    check_settings(device, True)
    show_time_picker(device)
    ok = device.wait("android:id/button1", "resource-id")
    check_label(device.image("time-picker-dark"), ok, True, "native time picker action")
    device.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    device.wait("뒤로")

    device.adb("shell", "cmd", "uimode", "night", "no")
    check_settings(device, False)
    device.adb("shell", "cmd", "uimode", "night", "yes")
    check_settings(device, True)

    device.tap(device.wait("뒤로"))
    device.tap(device.wait("설정", "content-desc"))
    device.wait("내 근무")
    direct = next((n for n in device.tree().iter("node") if n.get("text") == "직접 입력"), None)
    if direct is not None:
        device.tap(direct)
    device.tap(device.wait("android.widget.EditText", "class"))
    device.adb("shell", "input", "text", "AppearanceTest")
    device.tap(device.wait("뒤로"))
    prompt = device.wait("저장할까요?")
    check_label(device.image("unsaved-dark"), prompt, True, "unsaved settings dialog")
    device.tap(device.wait("저장하지 않고 닫기"))
    device.wait("설정", "content-desc")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", help="adb emulator serial (optional with just one emulator)")
    parser.add_argument("--output-dir", type=Path, help="save screen captures for inspection")
    args = parser.parse_args()
    device = Device(device_serial(args.serial), args.output_dir)
    original = device.adb("shell", "cmd", "uimode", "night").decode()
    mode = re.search(r"Night mode:\s*(auto|no|yes|custom)\b", original)
    if not mode:
        raise RuntimeError(f"Could not read original system theme: {original}")
    try:
        test_appearance(device)
    except Exception:
        device.report_failure()
        raise
    finally:
        device.adb("shell", "cmd", "uimode", "night", mode[1])
    print("Passed home, calendar, Settings edges and text, time picker, unsaved dialog and theme switching.")


if __name__ == "__main__":
    main()
