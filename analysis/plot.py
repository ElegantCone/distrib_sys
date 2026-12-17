import argparse
import csv
from pathlib import Path

if __package__:
    from . import data, figures, overview
else:
    import figures
    import data
    import overview


def summarize(runs, output):
    trials = list(data.trial_rows(runs))
    summaries = list(data.summary_rows(trials))
    data.write_csv(output / "trials.csv", trials)
    data.write_csv(output / "summary.csv", summaries)
    return summaries


def main():
    parser = argparse.ArgumentParser(description="Сводка по прогонам, графики сравнения и трафик узлов")
    parser.add_argument("input", type=Path, help="каталог серии с журналами в raw/")
    parser.add_argument("--out", type=Path, help="каталог графиков или отдельной сводки (по умолчанию figures/ или processed/)")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--figures", action="store_true", help="построить все графики для run или suite без записи CSV")
    mode.add_argument("--comparison", action="store_true", help="сравнить один и три прохода или контакта")
    mode.add_argument("--traffic", type=int, nargs="+", metavar="ID",
                      help="построить только график трафика одного или двух сообщений")
    args = parser.parse_args()
    figures_dir = args.out or args.input / "figures"
    try:
        raw = list(data.run_rows(args.input))
        runs = data.load_runs(args.input, raw)
        if args.comparison or len(runs) > 1:
            groups = data.group_comparison(runs.values())
        if args.figures:
            if len(runs) == 1:
                figures.node_traffic(list(runs.values()), figures_dir / "traffic.png")
            else:
                trials = overview.overview_trials(raw)
                figures.comparison(groups, data.summary_rows(trials), figures_dir)
                overview.draw_overview(trials, figures_dir / "overview.png")
            print(f"Графики в {figures_dir}")
            return
        if args.traffic:
            if len(args.traffic) > 2:
                parser.error("Укажите один или два номера сообщений")
            for run_id in args.traffic:
                if run_id not in runs:
                    parser.error(f"Нет сообщения №{run_id}")
            figures.node_traffic([runs[i] for i in args.traffic], figures_dir / "traffic.png")
            print(f"График сохранён в {figures_dir / 'traffic.png'}")
            return
        processed = args.input / "processed"
        if args.out and not args.comparison:
            processed = args.out
        processed.mkdir(parents=True, exist_ok=True)
        rows = summarize(raw, processed)
        print(f"Сводка в {processed / 'summary.csv'}")
        if args.comparison:
            figures.comparison(groups, rows, figures_dir)
            print(f"Графики в {figures_dir}")
    except (OSError, KeyError, ValueError, csv.Error) as error:
        parser.error(f"Ошибка обработки журналов: {error}")


if __name__ == "__main__":
    main()
