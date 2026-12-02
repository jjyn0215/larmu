"""Contact sheets for design/ring-ux: one PNG per draft from the desktopTest captures (RingUxShots, LARMU_SHOTS).

usage: python3 contact_sheet.py <shots dir> <out dir> <font.ttf> [<current shots dir>]
Each capture is scaled to 360 px wide (the 1x dp size) under a short label; rows of 5.
"""
import os
import sys

from PIL import Image, ImageDraw, ImageFont

LABELS = {
    "01-personal": "개인",
    "02-group-online": "그룹 (온라인)",
    "03-group-offline": "그룹 (오프라인)",
    "04-locked-group": "잠금 중 (그룹 알람)",
    "05-two-ringing": "동시 울림 2개",
    "06-snooze-spent": "스누즈 소진",
    "07-test": "시험 울림",
    "08-limited": "제한 모드",
    "09-en-12h-200pct": "영문 12시간 200% (첫 화면)",
    "09-en-12h-200pct-end": "영문 200% (끝까지 내림)",
    "10-sliding": "밀고 있는 중",
    "10-holding": "누르고 있는 중",
    "10-after-stop-group": "끈 뒤: 그룹 보내기 유예",
    "11-after-stop-offline": "끈 뒤: 오프라인",
    "12-after-stop-locked": "끈 뒤: 잠금 중",
    "13-after-snooze-group": "미룬 뒤: 그룹",
    "14-two-ringing-next": "동시 울림: 첫 알람 끈 뒤",
    "15-en-200pct-after-stop": "끈 뒤: 영문 200% (첫 화면)",
    "15-en-200pct-after-stop-end": "끈 뒤: 영문 200% (끝까지 내림)",
    "16-snooze-adjusted": "스누즈 −/+ 로 10분",
    "02-group": "그룹 (첫 화면)",
    "16-first-ring-10min": "처음 울림, 스누즈 10분 설정",
    "10-held-group": "끈 뒤: 그룹 보내기 보류",
    "11-held-offline": "끈 뒤: 오프라인",
    "12-held-locked": "끈 뒤: 잠금 중",
    "13-held-snooze": "미룬 뒤: 그룹",
    "14-held-band": "동시 울림: 첫 알람 끈 뒤",
    "15-held-en-200pct": "끈 뒤: 영문 200%",
    "17-day-10h": "낮 10:00 하늘",
    "18-night-23h": "밤 23:30 하늘",
}
TITLES = {
    "A": "시안 A  밀어서 끄기 + 위에 스누즈, 범위는 버튼 밖 한 줄, 여기서만 끄기 항상",
    "B": "시안 B  큰 끄기 + 작은 스누즈, 그룹 범위는 끈 뒤 한 단계(보내기 유예 + 나만 끄기)",
    "C": "시안 C  시계를 길게 눌러 끄기 + 스누즈 하나, 그룹은 한 줄과 작은 나만 끄기",
    "D": "시안 D  큰 한 줄 시각 + 둥근 끄기 + −/+ 스누즈 알약, 지금 시각의 하늘, 그룹은 끈 뒤 5초",
    "impl": "구현  공용 RingScreen (D1 화면, D2 −/+, D3 그룹 끈 뒤 5초)",
    "current": "현재 (master, copy-diet 후)",
}
CURRENT = {
    "01-ring-one": "개인",
    "01-ring-group-offline": "그룹 (오프라인)",
    "01-ring-locked": "잠금 중",
    "01-ring-multi": "동시 울림 2개",
    "01-ring-snooze-spent": "스누즈 소진",
    "01-ring-test": "시험 울림",
    "01-ring-limited": "제한 모드",
    "01-ring-en-12h-200pct": "영문 12시간 200%",
}

W = 360
GAP = 24
LABEL_H = 40
PER_ROW = 5
BG = (246, 244, 240)


def sheet(items, title, font_path, out):
    tiles = []
    for path, label in items:
        im = Image.open(path).convert("RGB")
        h = round(im.height * W / im.width)
        tiles.append((im.resize((W, h), Image.LANCZOS), label))
    rows = [tiles[i:i + PER_ROW] for i in range(0, len(tiles), PER_ROW)]
    title_h = 76
    width = GAP + PER_ROW * (W + GAP)
    height = title_h + sum(LABEL_H + max(t.height for t, _ in r) + GAP for r in rows) + GAP
    out_im = Image.new("RGB", (width, height), BG)
    d = ImageDraw.Draw(out_im)
    big = ImageFont.truetype(font_path, 30)
    small = ImageFont.truetype(font_path, 20)
    d.text((GAP, 24), title, fill=(30, 30, 40), font=big)
    y = title_h
    for r in rows:
        x = GAP
        for t, label in r:
            d.text((x + 2, y + 8), label, fill=(60, 60, 70), font=small)
            out_im.paste(t, (x, y + LABEL_H))
            x += W + GAP
        y += LABEL_H + max(t.height for t, _ in r) + GAP
    out_im.save(out, optimize=True)


def main():
    shots, out, font = sys.argv[1], sys.argv[2], sys.argv[3]
    current = sys.argv[4] if len(sys.argv) > 4 else None
    os.makedirs(out, exist_ok=True)
    for draft in ("A", "B", "C", "D", "impl"):
        folder = os.path.join(shots, draft)
        if not os.path.isdir(folder):
            continue
        names = sorted(n[:-4] for n in os.listdir(folder) if n.endswith(".png"))
        items = [(os.path.join(folder, n + ".png"), LABELS.get(n, n)) for n in names]
        sheet(items, TITLES[draft], font, os.path.join(out, f"sheet-{draft}.png"))
    if current:
        items = [(os.path.join(current, n + ".png"), label) for n, label in CURRENT.items() if os.path.exists(os.path.join(current, n + ".png"))]
        sheet(items, TITLES["current"], font, os.path.join(out, "sheet-current.png"))


if __name__ == "__main__":
    main()
