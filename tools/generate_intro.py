"""生成 D 大调 / 80 BPM 引子与无旋律加载铺底，仅写入这两个新资源。

运行：python3 tools/generate_intro.py
试听是离线近似混音，包含三秒加载与正片前十二秒，不代替头显试听。
"""
from pathlib import Path
import json
import wave
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'app/src/main/assets/audio'
PREVIEW = ROOT.parent.parent / 'design/submission'
SR = 44100
BEAT = .75
DRUM_IN = 4.0
rng = np.random.default_rng(20261219)


def freq(note):
    return 440 * 2 ** ((note - 69) / 12)


def add(buf, at, sound):
    start = round(at * SR)
    count = min(len(sound), len(buf) - start)
    if count > 0:
        buf[start:start + count] += sound[:count]


def pad(notes, duration, level, attack=.25, release=.4):
    t = np.arange(round(duration * SR)) / SR
    signal = sum(np.sin(2 * np.pi * freq(n) * t) +
                 .16 * np.sin(4 * np.pi * freq(n) * t) for n in notes)
    envelope = np.minimum(t / attack, 1) * np.minimum((duration - t) / release, 1)
    return signal * envelope * level / len(notes)


def chime(note, duration=1.2):
    t = np.arange(round(duration * SR)) / SR
    signal = sum(g * np.sin(2 * np.pi * freq(note) * ratio * t) * np.exp(-decay * t)
                 for ratio, g, decay in [(1, 1, 3), (2, .3, 5), (2.76, .12, 8)])
    return .045 * signal * np.minimum(t / .006, 1) * np.minimum((duration - t) / .08, 1)


def snare(level):
    t = np.arange(round(.18 * SR)) / SR
    noise = np.diff(rng.standard_normal(len(t)), prepend=0)
    signal = .6 * noise + .4 * np.sin(2 * np.pi * 185 * t)
    return level * signal * np.exp(-24 * t) * np.minimum(t / .003, 1) * np.minimum((.18 - t) / .03, 1)


def write(path, signal):
    assert np.isfinite(signal).all()
    assert np.max(np.abs(signal)) < .98, f'电平过高: {path}'
    path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(path), 'wb') as wav:
        wav.setparams((1, 2, SR, 0, 'NONE', 'not compressed'))
        wav.writeframes((signal * 32767).astype('<i2').tobytes())


def read(name):
    with wave.open(str(ASSETS / name), 'rb') as wav:
        assert wav.getframerate() == SR and wav.getnchannels() == 1 and wav.getsampwidth() == 2
        return np.frombuffer(wav.readframes(wav.getnframes()), dtype='<i2').astype(float) / 32768


def main():
    # 一小节无旋律 D 和弦，频率落在循环周期上，首尾自然连续。
    t = np.arange(round(3 * SR)) / SR
    bed = sum(np.sin(2 * np.pi * (round(freq(n) * 3) / 3) * t)
              for n in [50, 57, 62, 66]) * .045
    intro = np.zeros(round(4.4 * SR))
    add(intro, 0, pad([50, 57, 62, 66], 2.85, .17, attack=.4, release=.35))
    add(intro, 2.5, pad([45, 57, 61, 64], 1.5, .13, attack=.18, release=.3))
    # 拾拍对齐第 4 秒鼓手正拍：.25 / 1 / 1.75 / 2.5 / 3.25 / 4。
    for at, note in [(.25, 74), (1, 78), (1.75, 81), (2.5, 76), (3.25, 73)]:
        add(intro, at, chime(note))
    for index, at in enumerate(np.arange(2.5, 4, BEAT / 4)):
        add(intro, at, snare(.008 + index * .002))
    add(intro, 4, pad([50, 57, 62, 66], .4, .09, attack=.02, release=.38))
    # 稀疏短反射营造尾音，不额外拉长演出时间。
    dry = intro.copy()
    for delay, gain in [(.065, .14), (.13, .08), (.21, .04)]:
        add(intro, delay, dry * gain)
    intro[-round(.12 * SR):] *= np.linspace(1, 0, round(.12 * SR))
    write(ASSETS / 'loading_bed.wav', bed)
    write(ASSETS / 'intro.wav', intro)

    # 试听：近似应用混音的电平、入场与增益包络，并保留传送门音效。
    show = np.zeros(12 * SR)
    add(show, 0, read('intro.wav') * 1.15)
    amb = read('ambience.wav')
    show += np.resize(amb, len(show)) * .32 * .55 * (1 - np.exp(-np.arange(len(show)) / (SR * .12)))
    add(show, 0, read('portal_open.wav') * .35)
    add(show, 3.25, read('gong.wav') * .30)
    for name, at, trim in [('drums', 4, 1.2), ('bass', 10, .42), ('keys', 10, .42)]:
        stem = read(name + '.wav')
        count = round((12 - at) * SR)
        # 贝斯/键盘采样也从第 4 秒计时，与应用中的同源声部一致。
        offset = round((at - 4) * SR)
        source = np.resize(stem, offset + count)[offset:]
        ramp = 1 - np.exp(-np.arange(count) / (SR * .02))
        add(show, at, source * trim * ramp)
    add(show, 10, read('harmony_1.wav') * .52)
    preview = np.zeros(15 * SR)
    preview[:3 * SR] = bed * .35
    preview[:round(.2 * SR)] *= np.linspace(0, 1, round(.2 * SR))
    fade_t = np.arange(round(.4 * SR)) / SR
    add(preview, 3, bed[:len(fade_t)] * .35 * (1 - fade_t / .4) ** 2)
    add(preview, 3, show)
    raw_peak = float(np.max(np.abs(preview)))
    magnitude = np.abs(preview)
    limited = np.sign(preview) * (.72 + .28 * np.tanh((magnitude - .72) / .28))
    preview = np.where(magnitude > .72, limited, preview)
    write(PREVIEW / 'music-intro-transition-preview.wav', preview)
    metrics = {
        'sample_rate': SR, 'bpm': 80, 'key': 'D major', 'intro_seconds': len(intro) / SR,
        'drummer_show_seconds': DRUM_IN, 'preview_seconds': len(preview) / SR,
        'raw_preview_peak': raw_peak, 'intro_peak': float(np.max(np.abs(intro))),
        'loading_loop_boundary_step': float(abs(bed[-1] - bed[0])),
        'intro_last_sample': float(intro[-1]),
        'transition_100ms_rms': [float(np.sqrt(np.mean(show[round(at*SR):round((at+.1)*SR)] ** 2)))
                               for at in np.arange(3.5, 4.5, .1)],
    }
    assert len(intro) == round(4.4 * SR)
    assert abs(bed[-1] - bed[0]) < .01
    assert min(metrics['transition_100ms_rms']) > .001, '鼓手衔接出现静音缺口'
    (PREVIEW / 'music-intro-verification.json').write_text(json.dumps(metrics, indent=2) + '\n')
    print(json.dumps(metrics, indent=2))


if __name__ == '__main__':
    main()
