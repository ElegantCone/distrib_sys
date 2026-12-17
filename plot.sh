#!/usr/bin/env bash
set -euo pipefail

project=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
if [[ $# -eq 0 || "$1" == --help || "$1" == -h ]]; then
    echo "Использование: ./plot.sh КАТАЛОГ_ЗАПУСКА [--out КАТАЛОГ_ГРАФИКОВ]"
    echo "Читает журналы из raw/ и сохраняет PNG по умолчанию в figures/ рядом с raw/."
    [[ $# -gt 0 ]] || exit 2
    exit 0
fi

python="$project/.venv/bin/python"
if [[ ! -x "$python" ]]; then
    if python3 -c 'import matplotlib' 2>/dev/null; then
        python=python3
    else
        python3 -m venv "$project/.venv"
    fi
fi
if [[ "$python" != python3 ]]; then
    "$python" -m pip install --quiet --disable-pip-version-check -r "$project/analysis/requirements.txt"
fi

exec "$python" "$project/analysis/plot.py" --figures "$@"
