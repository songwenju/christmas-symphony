"""生成一面 D 调大锣的采样，用于鼓手入场和谢幕的收尾重音。"""
from pathlib import Path
import wave
import numpy as np

SR = 44100
OUT = Path(__file__).resolve().parents[1] / 'app/src/main/assets/audio/gong.wav'
rng = np.random.default_rng(20261220)


def main():
    duration = 4.0
    t = np.arange(round(duration * SR)) / SR
    # 基频落在 D2；非谐分音制造锣特有的金属轰鸣。
    f0 = 73.42 * (1 - .012 * np.clip(t / duration, 0, 1))
    signal = np.zeros_like(t)
    for ratio, gain, decay in [(1, 1.0, .55), (1.52, .62, .75), (2.01, .48, .95),
                               (2.53, .34, 1.15), (3.04, .24, 1.4), (3.61, .16, 1.7),
                               (4.27, .11, 2.0), (5.13, .07, 2.4)]:
        # 轻微失谐的双分音产生缓慢拍频，尾音会呼吸而不是死板衰减。
        for detune, weight in [(1.0, 1.0), (1.0025, .6)]:
            phase = 2 * np.pi * np.cumsum(f0 * ratio * detune) / SR
            signal += weight * gain * np.sin(phase) * np.exp(-decay * t)
    strike = np.diff(rng.standard_normal(len(t)), prepend=0)
    signal += .55 * strike * np.exp(-t * 55)
    bloom = np.clip(t / .05, 0, 1) * np.exp(-t * .5)
    signal += .18 * np.sin(2 * np.pi * 146.8 * t) * bloom
    signal *= np.clip(t / .004, 0, 1) * np.clip((duration - t) / .25, 0, 1)
    signal = signal / np.max(np.abs(signal)) * .62
    assert np.isfinite(signal).all() and np.max(np.abs(signal)) < .98
    with wave.open(str(OUT), 'wb') as wav:
        wav.setparams((1, 2, SR, 0, 'NONE', 'not compressed'))
        wav.writeframes((signal * 32767).astype('<i2').tobytes())
    print(f'{OUT.name} {duration:.2f}s peak={np.max(np.abs(signal)):.3f} bytes={OUT.stat().st_size}')


if __name__ == '__main__':
    main()
