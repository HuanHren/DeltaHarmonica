"""Render the RootOfflineSimulator CSV traces as a portable, offline timeline."""

import argparse
import csv
import json
from pathlib import Path


PAGE = """<!doctype html>
<html lang="zh-CN">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>DeltaHarmonica 离线触控时间线</title>
<style>
  * { box-sizing: border-box }
  body { margin: 0 auto; max-width: 1120px; padding: 2rem 1rem; font: 15px/1.5 system-ui,sans-serif; color: #173047; background: #f9fbfc }
  h1 { margin: 0; font-size: 1.6rem }
  h2 { margin-bottom: .5rem; font-size: 1.1rem }
  header { display: flex; flex-wrap: wrap; align-items: end; gap: 1rem; justify-content: space-between }
  label { display: block; font-weight: 600 }
  select, input { font: inherit; vertical-align: middle }
  select { max-width: 100%; border: 1px solid #8495a6; border-radius: 4px; padding: .4rem }
  .muted { color: #50667a }
  .row { display: grid; grid-template-columns: 7.5rem 1fr; align-items: center; gap: .6rem; margin-bottom: .3rem }
  .track { height: 1.4rem; background: #e8eef3; border-radius: 2px; position: relative; overflow: hidden }
  .bar { position: absolute; min-width: 3px; height: 35%; border-radius: 2px }
  .plan { top: 10%; background: #879db2 }
  .actual { bottom: 10%; background: #08766f }
  .unknown { background: #b34b18 }
  .scroll { overflow: auto; max-height: 30rem; border: 1px solid #d6e0e8; padding: .75rem; background: white }
  table { border-collapse: collapse; background: white; width: 100%; font-variant-numeric: tabular-nums }
  th, td { padding: .35rem .55rem; border-bottom: 1px solid #e0e7ed; text-align: left; white-space: nowrap }
  th { background: #e8eef3; position: sticky; top: 0 }
</style>
<header>
  <div><h1>DeltaHarmonica 离线触控时间线</h1><div class="muted">虚拟输入后端 · 时间单位 ms</div></div>
  <label>样本 <select id="sample"></select></label>
</header>
<h2>触点生命周期</h2>
<p class="muted">上方灰色条为计划，下方绿色条为派发至释放确认，橙色表示释放未确认。</p>
<label>可见起始时间 <input id="offset" type="range" min="0" value="0" step="1"> <output id="window"></output></label>
<div class="scroll" id="tracks" aria-label="触点时间线"></div>
<h2>逐事件回执</h2>
<div class="scroll"><table id="events"></table></div>
<script id="data" type="application/json">__DATA__</script>
<script>
'use strict';
const samples = JSON.parse(document.querySelector('#data').textContent);
const select = document.querySelector('#sample');
const offset = document.querySelector('#offset');
const tracks = document.querySelector('#tracks');
const events = document.querySelector('#events');
const columns = [
  ['event','事件'], ['pointer','触点'], ['source','曲谱行'], ['target','目标'], ['action','动作'],
  ['planned_ms','计划'], ['ready_ms','就绪'], ['dispatch_ms','派发'], ['ack_ms','确认'],
  ['dependency','前置事件'], ['result','结果'], ['release','释放'], ['constraints','约束']
];
for (const name of Object.keys(samples)) select.add(new Option(name, name));

function cell(row, tag, text) {
  const item = document.createElement(tag);
  item.textContent = text;
  row.append(item);
}

function bar(track, kind, start, end, left, span) {
  if (end < left || start > left + span) return;
  const element = document.createElement('span');
  const clippedStart = Math.max(start, left);
  const clippedEnd = Math.min(end, left + span);
  element.className = 'bar ' + kind;
  element.style.left = 100 * (clippedStart - left) / span + '%';
  element.style.width = 100 * (clippedEnd - clippedStart) / span + '%';
  element.title = `${start} – ${end} ms`;
  track.append(element);
}

function render(drawTable) {
  const rows = samples[select.value];
  const total = Math.max(1, ...rows.map(row => Number(row.ack_ms || row.dispatch_ms)));
  const span = Math.min(total, 8000);
  offset.max = Math.max(0, total - span);
  offset.disabled = Number(offset.max) === 0;
  const left = Number(offset.value);
  document.querySelector('#window').textContent = `${left} – ${left + span} ms`;
  const releases = new Map(rows.filter(row => row.action !== 'DOWN').map(row => [row.pointer, row]));
  tracks.replaceChildren();
  for (const down of rows.filter(row => row.action === 'DOWN')) {
    const up = releases.get(down.pointer);
    const end = Number(up?.ack_ms || up?.dispatch_ms || down.dispatch_ms);
    if (end < left || Number(down.dispatch_ms) > left + span) continue;
    const row = document.createElement('div');
    row.className = 'row';
    cell(row, 'span', `${down.target} · ${down.source}`);
    const track = document.createElement('div');
    track.className = 'track';
    if (up?.planned_ms) bar(track, 'plan', Number(down.planned_ms), Number(up.planned_ms), left, span);
    bar(track, up?.ack_ms ? 'actual' : 'actual unknown', Number(down.dispatch_ms), end, left, span);
    row.append(track);
    tracks.append(row);
  }
  if (!drawTable) return;
  events.replaceChildren();
  events.setAttribute('aria-label', `Session ${rows[0].session}`);
  const heading = events.createTHead().insertRow();
  for (const [, label] of columns) cell(heading, 'th', label);
  const body = events.createTBody();
  for (const event of rows) {
    const row = body.insertRow();
    for (const [key] of columns) cell(row, 'td', event[key]);
  }
}

select.addEventListener('change', () => { offset.value=0; render(true); });
offset.addEventListener('input', () => render(false));
render(true);
</script>
"""


def read_traces(directory):
    traces = {}
    for path in sorted(directory.glob('*.csv')):
        with path.open(encoding='utf-8', newline='') as stream:
            rows = list(csv.DictReader(stream))
        if rows:
            traces[path.stem] = rows
    if not traces:
        raise SystemExit('No dispatch traces in the supplied directory.')
    return traces


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('traces', type=Path, help='directory containing CSV test traces')
    parser.add_argument('output', type=Path, help='output HTML file')
    args = parser.parse_args()
    payload = json.dumps(read_traces(args.traces), ensure_ascii=False).replace('<', '\\u003c')
    args.output.write_text(PAGE.replace('__DATA__', payload), encoding='utf-8')


if __name__ == '__main__':
    main()
