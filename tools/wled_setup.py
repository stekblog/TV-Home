#!/usr/bin/env python3
"""Gives a WLED board the settings TVHome was tuned with, then restarts it and checks that they stuck.

    python3 wled_setup.py <WLED_IP> --leds 129                    # 5 V 2 A supply, dark room
    python3 wled_setup.py <WLED_IP> --leds 129 --brightness 100   # softer
    python3 wled_setup.py <WLED_IP> --leds 129 --dry-run          # only show what would change
"""
import argparse, json, socket, time


def ask(ip, method, path, body=None):
    data = json.dumps(body).encode() if body else b""
    for attempt in range(6):  # while it reconnects to the Wi-Fi the board is gone for a few seconds
        try:
            s = socket.create_connection((ip, 80), 4)
            break
        except OSError:
            if attempt == 5:
                raise SystemExit(f"No answer from {ip}: is the board on, and on this network?")
            time.sleep(2)
    with s:
        s.settimeout(4)
        s.sendall(f"{method} {path} HTTP/1.1\r\nHost: wled\r\nContent-Type: application/json\r\nContent-Length: {len(data)}\r\n\r\n".encode() + data)
        got = b""
        while True:  # WLED may keep the connection open: stop when the JSON is complete
            try:
                chunk = s.recv(4096)
            except OSError:
                return None
            if not chunk:
                return None
            got += chunk
            parts = got.split(b"\r\n\r\n", 1)
            if len(parts) == 2:
                try:
                    return json.JSONDecoder().raw_decode(parts[1].decode())[0]
                except ValueError:
                    pass


def settings(cfg):
    """The settings this script cares about, with the names of the WLED pages."""
    led, live = cfg["hw"]["led"], cfg["if"]["live"]
    return {
        "LED length": led["ins"][0]["len"],
        "Maximum PSU current (mA)": led["maxpwr"],
        "LEDs on after power up": cfg["def"]["on"],
        "Default brightness": cfg["def"]["bri"],
        "Off refresh": led["ins"][0]["ref"],
        "Receive UDP realtime": live["en"],
        "Realtime timeout (ms)": live["timeout"] * 100,
        "Force max brightness": live["maxbri"],
        "Disable realtime gamma": live["no-gc"],
        "Wi-Fi sleep": cfg["wifi"]["sleep"],
    }


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("ip")
    p.add_argument("--leds", type=int, required=True, help="how many LEDs are on the strip, 1 to 480")
    p.add_argument("--brightness", type=int, default=155, help="20 to 255 (default 155)")
    p.add_argument("--limit", type=int, default=1000, help="most current the strip may draw, in mA (default 1000)")
    p.add_argument("--supply", type=int, default=2000, help="what your 5 V power supply gives, in mA (default 2000)")
    p.add_argument("--dry-run", action="store_true")
    a = p.parse_args()
    if not 1 <= a.leds <= 480:
        p.error("--leds must be between 1 and 480: more do not fit in one packet")
    if not 20 <= a.brightness <= 255:
        p.error("--brightness must be between 20 and 255")
    if not 200 <= a.limit <= a.supply * 0.9:
        p.error(f"--limit must be between 200 and {int(a.supply * 0.9)}: stay 10% under what the power supply gives")

    cfg = ask(a.ip, "GET", "/json/cfg")
    if not cfg or "hw" not in cfg:
        raise SystemExit("That address answers, but not like a WLED board.")
    if len(cfg["hw"]["led"]["ins"]) != 1:
        raise SystemExit("This board drives more than one strip: set it by hand from its web page.")
    before = settings(cfg)
    led = cfg["hw"]["led"]
    led["total"] = led["ins"][0]["len"] = a.leds
    led["maxpwr"] = led["ins"][0]["maxpwr"] = a.limit
    led["ins"][0]["ref"] = True  # keeps sending "off": otherwise the data pin is left high and stray LEDs may light up
    change = {
        "hw": {"led": led},  # pin, strip type and colour order stay as they are
        "def": {"ps": 0, "on": False, "bri": a.brightness},
        "if": {"live": {"en": True, "timeout": 100, "maxbri": False, "no-gc": True}},
        "wifi": {"sleep": False},
    }
    want = {
        "LED length": a.leds, "Maximum PSU current (mA)": a.limit, "LEDs on after power up": False,
        "Default brightness": a.brightness, "Off refresh": True, "Receive UDP realtime": True, "Realtime timeout (ms)": 10000,
        "Force max brightness": False, "Disable realtime gamma": True, "Wi-Fi sleep": False,
    }
    for name in want:
        print(f"{name:26} {before[name]}" + ("" if before[name] == want[name] else f"  ->  {want[name]}"))
    if before == want:
        return print("Nothing to change.")
    if a.dry_run:
        return print("Dry run: nothing sent.")

    ask(a.ip, "POST", "/json/cfg", change)
    time.sleep(2)
    # without a restart the strip stays black if the TV is already sending colours
    ask(a.ip, "POST", "/json/state", {"rb": True})
    print("Restarting the board...")
    time.sleep(9)
    after = settings(ask(a.ip, "GET", "/json/cfg") or cfg)
    wrong = [n for n in want if after[n] != want[n]]
    print("Done." if not wrong else "These did not stick, set them from the web page: " + ", ".join(wrong))
    raise SystemExit(bool(wrong))


if __name__ == "__main__":
    main()
