"""Announce a published stable release in the altvOS Telegram group."""

import html
import http.client
import json
import os
from pathlib import Path
import re

GROUP = "@altvOS"


def changes(body):
    # Bilingual notes in docs/releases put installation instructions after the list.
    sections = re.split(r"(?im)^#{1,6}\s+Что нового[ \t:]*\r?$", body or "", maxsplit=1)
    text = re.split(r"(?m)^#{1,6} ", sections[-1], maxsplit=1)[0] if len(sections) > 1 else sections[0]
    items = []
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "Full Changelog" in line:
            continue
        if re.search(r"(?i)\bassets\b|\.apk\b|/releases/download/|скача(ть|йте) APK", line):
            continue
        line = re.sub(r"^[-*+]\s+", "", line)
        line = re.sub(r"\[([^]]+)\]\([^)]+\)", r"\1", line)
        line = re.sub(r"https?://\S+", "", line).replace("**", "").replace("`", "").strip()
        if line:
            items.append("• " + line)
    text = "\n".join(items)
    # Reserve room for the title and footer, even with non-BMP characters.
    if len(text.encode("utf-16-le")) > 7000:
        text = text.encode("utf-16-le")[:7000].decode("utf-16-le", "ignore").rstrip() + "…"
    return html.escape(text, quote=False)


def announcement(release):
    tag = release["tag_name"]
    if not re.fullmatch(r"v[0-9]{1,9}(?:\.[0-9]{1,9}){2}", tag):
        raise SystemExit("Expected a stable vX.Y.Z tag")
    url = f"https://github.com/glukhsergey/altvOS/releases/tag/{tag}"
    if release["html_url"] != url:
        raise SystemExit("Unexpected GitHub release URL")
    notes = changes(release.get("body"))
    notes_file = Path("docs/releases") / f"{tag}.md"
    if not notes and notes_file.is_file():
        notes = changes(notes_file.read_text())
    parts = [f"🚀 <b>Вышла altvOS {tag[1:]}!</b>"]
    if notes:
        parts.append("<b>Что нового</b>\n" + notes)
    parts.append("Чтобы обновиться, откройте <b>Настройки → Система → Проверить обновления</b>.")
    parts.append(f'🔗 <a href="{url}">Подробнее о релизе</a>')
    return "\n\n".join(parts)


def telegram(method, **params):
    token = os.environ.get("TELEGRAM_BOT_TOKEN", "").strip()
    if not token:
        raise SystemExit("Set the TELEGRAM_BOT_TOKEN Actions secret")
    conn = http.client.HTTPSConnection("api.telegram.org", timeout=20)
    try:
        conn.request("POST", f"/bot{token}/{method}", json.dumps(params),
                     {"Content-Type": "application/json"})
        response = conn.getresponse()
        data = json.load(response)
        if not data.get("ok"):
            raise SystemExit(f"Telegram {method} failed (HTTP {response.status})")
        return data["result"]
    except (OSError, ValueError, http.client.HTTPException, KeyError):
        # Never log a request URL containing the bot token or retry an uncertain send.
        raise SystemExit(f"Telegram {method} could not be verified") from None
    finally:
        conn.close()


def main():
    event = os.environ["GITHUB_EVENT_NAME"]
    if event == "workflow_dispatch":
        release = json.loads((Path(os.environ["RUNNER_TEMP"]) / "preview.json").read_text())
    elif event == "release":
        payload = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
        if payload["action"] != "published":
            return
        release = payload["release"]
    else:
        return
    if release["draft"] or release["prerelease"]:
        return
    text = announcement(release)
    chat = telegram("getChat", chat_id=GROUP)
    if chat["type"] not in ("supergroup", "channel") or chat.get("username", "").lower() != GROUP[1:].lower():
        raise SystemExit("Unexpected Telegram destination")
    bot = telegram("getMe")
    member = telegram("getChatMember", chat_id=chat["id"], user_id=bot["id"])
    status = member["status"]
    if status in ("left", "kicked") or (status == "restricted" and not member.get("can_send_messages")):
        raise SystemExit("Bot cannot post in the group")
    if chat["type"] == "channel" and not member.get("can_post_messages"):
        raise SystemExit("Bot cannot post in the channel")
    if status == "member" and not chat.get("permissions", {}).get("can_send_messages", True):
        raise SystemExit("Group members cannot post")
    if event == "workflow_dispatch":
        print(f"Preview for {GROUP} (no message sent)\n{text}")
        return
    message = telegram("sendMessage", chat_id=chat["id"], text=text, parse_mode="HTML",
                       link_preview_options={"is_disabled": True})
    print(f"Posted message {message['message_id']} to {GROUP}")


if __name__ == "__main__":
    main()
