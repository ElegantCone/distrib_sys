# Исследование распространения информации в распределённых системах

## Запуск скрипта

```bash
./bench.sh --help
```
```bash
./bench.sh verify
```
```bash
./bench.sh run --algorithm gossip-push --nodes 4 \
  --contacts 1 --gossip-interval-ms 20 --seed 1 --out res-test/push
```
```bash
./bench.sh suite --out res-test/test-comparison
```

## Построение графиков

```bash
./plot.sh res-test/push --out res-test/graphs
```