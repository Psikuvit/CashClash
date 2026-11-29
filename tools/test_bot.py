"""
Cash Clash test bots - fake players that join your test server and only do what you tell them,
so you can test features that need more than one person (filling the queue, a Hunter's Mark
target, pushing or contesting the payload, combat logging...).

They never break or place blocks and never act on their own. They only obey the player named
with --owner, through chat:

    !bot <command>      every bot does it
    !bot2 <command>     only TestBot2 does it

Commands:
    come                walk to you
    follow / stop       follow you around / stop moving
    jump [n]            jump once, or n times
    sneak / unsneak
    look                look at you
    hit                 hit you once (combat log, assists, damage)
    attack <name>       hit that player once
    slot <1-9>          hold that hotbar slot
    use / release       right-click and hold with the main hand (eat, draw a bow) / let go
    useoff              right-click with the off hand
    swap                swap main and off hand
    say <text>          say it in chat
    cmd <command>       run a command, e.g.  !bot cmd cc join   (no slash)
    queue / leave       /cc join / /cc leave
    rejoin              disconnect and come back (rejoin tests)
    quit                disconnect for good
    status              say health, food and position

Setup (once):
    1. Install Node.js 18 or newer (https://nodejs.org).
    2. pip install javascript
       The first run downloads Mineflayer and its pathfinder through npm - that can take a minute.

The bots log in without a Microsoft account, so the TEST server needs  online-mode=false  in
server.properties - never turn that off on the real server. Mineflayer can lag behind the newest
Minecraft versions; if the bots can't join a 1.21.10 server, add ViaVersion + ViaBackwards to the
test server and pass --version with a version Mineflayer supports (e.g. --version 1.21.4).
Paper's connection throttle (bukkit.yml settings.connection-throttle, 4000 ms) refuses joins from
one address that come too fast, so the bots join --join-delay seconds apart.

Example - 7 bots so you and they make 8 for a game:
    python tools/test_bot.py --owner YourName --count 7
"""

import argparse
import threading
import time

from javascript import On, require

mineflayer = require("mineflayer")
pathfinder = require("mineflayer-pathfinder")


class TestBot:
    def __init__(self, name, args):
        self.name = name
        self.args = args
        self.number = name[len(args.prefix):]
        self.bot = None
        self.quitting = False
        self.connect()

    # ---------- connection ----------

    def connect(self):
        options = {
            "host": self.args.host,
            "port": self.args.port,
            "username": self.name,
            "auth": "offline",
            "hideErrors": False,
        }
        if self.args.version:
            options["version"] = self.args.version
        self.bot = mineflayer.createBot(options)
        self.bot.loadPlugin(pathfinder.pathfinder)
        bot = self.bot

        @On(bot, "spawn")
        def on_spawn(this, *_):
            bot.pathfinder.setMovements(self.movements())
            self.log("spawned")

        @On(bot, "kicked")
        def on_kicked(this, reason, *_):
            self.log(f"kicked: {reason}")

        @On(bot, "error")
        def on_error(this, err, *_):
            self.log(f"error: {err}")

        @On(bot, "end")
        def on_end(this, *_):
            self.log("disconnected")

        @On(bot, "whisper")
        def on_whisper(this, username, message, *_):
            if username == self.args.owner:
                self.handle(message)

        @On(bot, "messagestr")
        def on_message(this, message, position, json_msg, sender=None, *_):
            if position == "game_info" or "!bot" not in message:
                return
            if not self.from_owner(message, sender):
                return
            self.handle(message[message.index("!bot"):])

    def movements(self):
        movements = pathfinder.Movements(self.bot)
        movements.canDig = False
        movements.allow1by1towers = False
        try:
            movements.scafoldingBlocks.length = 0
        except Exception:
            pass
        return movements

    def player(self, username):
        try:
            return self.bot.players[username]
        except Exception:
            return None

    def from_owner(self, message, sender):
        owner = self.player(self.args.owner)
        if sender and owner:
            return str(sender) == str(owner.uuid)
        return self.args.owner in message.split("!bot")[0]

    def reconnect(self):
        self.bot.quit()
        time.sleep(self.args.join_delay)
        self.connect()

    # ---------- commands ----------

    def handle(self, text):
        words = text.strip().split()
        if not words:
            return
        target = words[0][len("!bot"):]
        if target and target != self.number:
            return
        if len(words) < 2:
            return
        command, rest = words[1].lower(), words[2:]
        try:
            self.run(command, rest)
        except Exception as exc:
            self.log(f"'{command}' failed: {exc}")

    def run(self, command, rest):
        bot = self.bot
        goals = pathfinder.goals

        if command == "come":
            owner = self.owner_entity()
            if owner:
                p = owner.position
                bot.pathfinder.setGoal(goals.GoalNear(p.x, p.y, p.z, 1))
        elif command == "follow":
            owner = self.owner_entity()
            if owner:
                bot.pathfinder.setGoal(goals.GoalFollow(owner, 1), True)
        elif command == "stop":
            bot.pathfinder.setGoal(None)
            bot.clearControlStates()
        elif command == "jump":
            times = int(rest[0]) if rest else 1
            threading.Thread(target=self.jump, args=(times,), daemon=True).start()
        elif command == "sneak":
            bot.setControlState("sneak", True)
        elif command == "unsneak":
            bot.setControlState("sneak", False)
        elif command == "look":
            owner = self.owner_entity()
            if owner:
                bot.lookAt(owner.position.offset(0, owner.height, 0))
        elif command == "hit":
            self.hit(self.args.owner)
        elif command == "attack" and rest:
            self.hit(rest[0])
        elif command == "slot" and rest:
            bot.setQuickBarSlot(max(0, min(8, int(rest[0]) - 1)))
        elif command == "use":
            bot.activateItem()
        elif command == "release":
            bot.deactivateItem()
        elif command == "useoff":
            bot.activateItem(True)
        elif command == "swap":
            bot._client.write("block_dig", {
                "status": 6, "location": {"x": 0, "y": 0, "z": 0}, "face": 0, "sequence": 0})
        elif command == "say" and rest:
            bot.chat(" ".join(rest))
        elif command == "cmd" and rest:
            bot.chat("/" + " ".join(rest))
        elif command == "queue":
            bot.chat("/cc join")
        elif command == "leave":
            bot.chat("/cc leave")
        elif command == "rejoin":
            threading.Thread(target=self.reconnect, daemon=True).start()
        elif command == "quit":
            self.quitting = True
            bot.quit()
        elif command == "status":
            p = bot.entity.position
            bot.chat(f"hp {bot.health:.0f} food {bot.food} at {p.x:.0f} {p.y:.0f} {p.z:.0f}")
        else:
            self.log(f"unknown command '{command}'")

    def jump(self, times):
        for _ in range(times):
            self.bot.setControlState("jump", True)
            time.sleep(0.25)
            self.bot.setControlState("jump", False)
            time.sleep(0.35)

    def hit(self, username):
        player = self.player(username)
        entity = player.entity if player else None
        if not entity:
            self.log(f"can't see {username}")
            return
        self.bot.lookAt(entity.position.offset(0, entity.height * 0.8, 0))
        self.bot.attack(entity)

    def owner_entity(self):
        owner = self.player(self.args.owner)
        if not owner or not owner.entity:
            self.log(f"can't see {self.args.owner} - come closer")
            return None
        return owner.entity

    def log(self, text):
        print(f"[{self.name}] {text}", flush=True)


def main():
    parser = argparse.ArgumentParser(description="Cash Clash test bots")
    parser.add_argument("--owner", required=True, help="your in-game name - the only player the bots obey")
    parser.add_argument("--host", default="localhost")
    parser.add_argument("--port", type=int, default=25565)
    parser.add_argument("--count", type=int, default=1, help="how many bots")
    parser.add_argument("--prefix", default="TestBot", help="bot names are <prefix>1, <prefix>2, ...")
    parser.add_argument("--version", default=None, help="Minecraft version to join as (default: auto)")
    parser.add_argument("--join-delay", type=float, default=5.0, help="seconds between bot joins")
    args = parser.parse_args()

    bots = []
    for i in range(1, args.count + 1):
        bots.append(TestBot(f"{args.prefix}{i}", args))
        if i < args.count:
            time.sleep(args.join_delay)

    print(f"{len(bots)} bot(s) started - type '!bot <command>' in game. Ctrl+C here to stop.", flush=True)
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        for test_bot in bots:
            test_bot.quitting = True
            test_bot.bot.quit()


if __name__ == "__main__":
    main()
