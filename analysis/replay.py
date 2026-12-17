import argparse
import csv
import json
from pathlib import Path

if __package__:
    from . import data
else:
    import data

TEMPLATE = Path(__file__).with_name("replay.template.html")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path, help="каталог серии с журналами в raw/")
    args = parser.parse_args()
    output = args.input / "replay.html"
    try:
        runs = list(data.load_runs(args.input).values())
        payload = json.dumps(runs, separators=(",", ":"), allow_nan=False)
        template = TEMPLATE.read_text(encoding="utf-8")
        page = template.replace("<!--RUNS-->", payload.replace("<", "\\u003c"))
        output.write_text(page, encoding="utf-8")
    except (OSError, KeyError, ValueError, csv.Error) as error:
        parser.error(f"Ошибка при сборке страницы: {error}")
    print(f"Сообщений в {output}: {len(runs)}")


if __name__ == "__main__":
    main()
