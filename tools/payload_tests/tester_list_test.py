"""Two bots play a payload game: mini shops, no server-side ghasts, arrows stop at the payload,
the defenders get the trail particles during setup, the respawn timer is the payload one."""
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import rcon  # noqa: E402
from javascript import On, require  # noqa: E402

mineflayer = require("mineflayer")
bots, heard, particles = {}, {}, {}

CART = "@e[type=block_display,tag=cc_payload,distance=..250,limit=1]"


def join(name):
    bot = mineflayer.createBot({"host": "127.0.0.1", "port": 25572, "username": name, "auth": "offline"})
    end = time.time() + 30
    while bot.entity is None and time.time() < end:
        time.sleep(0.25)
    heard[name] = []
    particles[name] = []

    @On(bot, "messagestr")
    def msg(this, message, *_):
        heard[name].append((time.time(), str(message)))

    @On(bot._client, "world_particles")
    def part(this, packet, *_):
        try:
            particles[name].append((time.time(), float(packet.x), float(packet.y), float(packet.z)))
        except Exception:
            pass

    bots[name] = bot
    time.sleep(5)


def run(cmd):
    return rcon.run(cmd)[0]


def pos(sel_at, sel):
    out = run(f"execute at {sel_at} run data get entity {sel} Pos")
    if "[" not in out:
        return None
    return [float(n) for n in out.split("[", 1)[1].split("]")[0].replace("d", "").split(",")]


def main():
    for n in ("BotA", "BotB"):
        join(n)
    for b in bots.values():
        b.chat("/cc join")
        time.sleep(1)

    start = time.time()
    setup_at = None
    while time.time() - start < 150:
        for n in bots:
            for t, h in heard[n]:
                if "set up" in h or "setup" in h.lower():
                    setup_at = setup_at or t
        if setup_at:
            break
        time.sleep(1)
    print("setup started:", bool(setup_at), flush=True)
    time.sleep(2)

    print("villagers:", run("execute at BotA if entity @e[type=villager,distance=..400]"), flush=True)
    for i in range(6):
        p = pos("BotA", f"@e[type=villager,distance=..400,limit=1,sort=nearest,tag=!x{i}]")
        if not p:
            break
        print("  villager at", [round(v, 1) for v in p], flush=True)
        run(f"execute at BotA run tag @e[type=villager,distance=..400,limit=1,sort=nearest,tag=!x{i}] add x{i}")
    print("server-side happy ghasts:", run("execute at BotA if entity @e[type=happy_ghast,distance=..400]"), flush=True)
    names = [n for n in bots]
    for n in names:
        print(n, "at", [round(v, 1) for v in (pos(n, n) or [0, 0, 0])], flush=True)

    trail = [(t, x, y, z) for n in names for (t, x, y, z) in particles[n]
             if 6.0 <= x <= 13.0 and 15.0 <= z <= 21.0 and -60.0 <= y <= -59.5]
    for n in names:
        near = [1 for (t, x, y, z) in particles[n] if 6.0 <= x <= 13.0 and 15.0 <= z <= 21.0 and -60.0 <= y <= -59.5]
        print(f"trail particles seen by {n}: {len(near)}", flush=True)

    c = pos("BotA", CART)
    print("cart at", c, flush=True)
    if c:
        run(f"execute at BotA run summon arrow {c[0] - 8} {c[1] + 1} {c[2]} "
            "{Motion:[1.5d,0.0d,0.0d],NoGravity:1b,Tags:[\"probe\"]}")
        time.sleep(1.5)
        a = pos("BotA", "@e[type=arrow,tag=probe,limit=1]")
        m = run("execute at BotA run data get entity @e[type=arrow,tag=probe,limit=1] Motion")
        print("probe arrow at", a, "motion", m[-60:], flush=True)

    # Wait for release, then the respawn timer on a death
    while time.time() - start < 260 and not any("released" in h for n in bots for t, h in heard[n]):
        time.sleep(1)
    time.sleep(2)
    after = len(particles[names[0]]) + len(particles[names[1]])
    time.sleep(2)
    late = [1 for n in names for (t, x, y, z) in particles[n][-200:]
            if t > time.time() - 1.5 and 6.0 <= x <= 13.0 and 15.0 <= z <= 21.0 and -60.0 <= y <= -59.5]
    print("trail particles after release (should be 0):", len(late), flush=True)
    t0 = time.time()
    run("kill BotA")
    for _ in range(14):
        time.sleep(1)
        gm = run("execute as BotA run data get entity BotA playerGameType")
        if gm.strip().endswith("0") and time.time() - t0 > 2:
            print(f"BotA back in survival after {time.time() - t0:.1f}s", flush=True)
            break
    for t, h in heard["BotA"][-12:]:
        print("  BotA chat:", h[:100], flush=True)


if __name__ == "__main__":
    try:
        main()
    except Exception:
        import traceback
        traceback.print_exc()
    finally:
        time.sleep(1)
        os._exit(0)
