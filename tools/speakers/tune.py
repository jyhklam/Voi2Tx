"""Tunes Voi2Tx's speaker thresholds (app/src/main/java/com/jyhklam/voi2tx/speakers/SpeakerTuning.kt).

Uses the same models and sherpa-onnx version as the app, on public meeting recordings from the
AMI corpus (single distant microphone, like a phone on a table), from Hugging Face:
diarizers-community/ami, sdm/test-00000-of-00003.parquet.

  pip install sherpa-onnx==1.13.8 soundfile numpy pyarrow
  python3 -I tune.py <ami.parquet> <segmentation model.onnx> <campplus .onnx> [meetings=3] [minutes=20]
"""
import io
import sys
import time

import numpy as np
import pyarrow.parquet as pq
import sherpa_onnx
import soundfile as sf

RATE = 16000


def load(parquet, n):
    t = pq.read_table(parquet)
    rows = t.to_pylist()[:n]
    out = []
    for r in rows:
        audio, rate = sf.read(io.BytesIO(r["audio"]["bytes"]), dtype="float32")
        if audio.ndim > 1:
            audio = audio.mean(axis=1)
        assert rate == RATE, rate
        turns = sorted(zip(r["timestamps_start"], r["timestamps_end"], r["speakers"]))
        out.append((r["audio"]["path"], audio, turns))
    return out


def diarizer(seg, emb, threshold, n=-1):
    cfg = sherpa_onnx.OfflineSpeakerDiarizationConfig(
        segmentation=sherpa_onnx.OfflineSpeakerSegmentationModelConfig(
            pyannote=sherpa_onnx.OfflineSpeakerSegmentationPyannoteModelConfig(model=seg), num_threads=1),
        embedding=sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=emb, num_threads=1),
        clustering=sherpa_onnx.FastClusteringConfig(num_clusters=n, threshold=threshold),
        min_duration_on=0.2, min_duration_off=0.5)
    assert cfg.validate()
    return sherpa_onnx.OfflineSpeakerDiarization(cfg)


def extractor(emb):
    cfg = sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=emb, num_threads=1)
    return sherpa_onnx.SpeakerEmbeddingExtractor(cfg)


def embed(ex, pcm):
    s = ex.create_stream()
    s.accept_waveform(RATE, pcm)
    s.input_finished()
    return np.array(ex.compute(s))


def cos(a, b):
    return float(np.dot(a, b) / (np.linalg.norm(a) * np.linalg.norm(b)))


def solo(turns, speaker, lo, hi, seconds):
    """Up to `seconds` of `speaker`'s speech in [lo, hi) where nobody else talks."""
    pieces, got = [], 0.0
    for s, e, who in turns:
        if who != speaker or e <= lo or s >= hi:
            continue
        s, e = max(s, lo), min(e, hi)
        if any(o != speaker and os < e and oe > s for os, oe, o in turns):
            continue
        take = min(e - s, seconds - got)
        if take <= 0.5:
            continue
        pieces.append((s, s + take))
        got += take
        if got >= seconds:
            break
    return pieces, got


def main():
    parquet, seg, emb = sys.argv[1:4]
    n = int(sys.argv[4]) if len(sys.argv) > 4 else 3
    minutes = int(sys.argv[5]) if len(sys.argv) > 5 else 20
    meetings = load(parquet, n)
    ex = extractor(emb)

    print("== speaker count per 10-minute window, by clustering threshold")
    for name, audio, turns in meetings:
        for w in range(minutes // 10):
            lo, hi = w * 600, (w + 1) * 600
            talk = {}
            for s, e, who in turns:
                if e > lo and s < hi:
                    talk[who] = talk.get(who, 0) + min(e, hi) - max(s, lo)
            ref = sum(1 for v in talk.values() if v >= 20)
            pcm = audio[lo * RATE:hi * RATE]
            row = []
            for th in (0.8, 0.9, 1.0, 1.1, 1.2, 1.3):
                t0 = time.time()
                spoke = {}
                for r in diarizer(seg, emb, th).process(pcm).sort_by_start_time():
                    spoke[r.speaker] = spoke.get(r.speaker, 0) + r.end - r.start
                # Counted like the reference: speakers with at least 20 s in the window.
                found = sum(1 for v in spoke.values() if v >= 20)
                row.append(f"{th}:{found}/{len(spoke)}({time.time() - t0:.0f}s)")
            print(f"{name} w{w} ref={ref} " + " ".join(row))

    print("== voice similarity of 60-s profiles (same person in different windows vs different people)")
    same, diff = [], []
    for name, audio, turns in meetings:
        people = sorted({w for _, _, w in turns})
        profiles = {}
        for p in people:
            for w in range(minutes // 10):
                pieces, got = solo(turns, p, w * 600, (w + 1) * 600, 60)
                if got >= 15:
                    pcm = np.concatenate([audio[int(s * RATE):int(e * RATE)] for s, e in pieces])
                    profiles[(p, w)] = embed(ex, pcm)
        keys = list(profiles)
        for i in range(len(keys)):
            for j in range(i + 1, len(keys)):
                (pa, wa), (pb, wb) = keys[i], keys[j]
                if wa == wb and pa == pb:
                    continue
                c = cos(profiles[keys[i]], profiles[keys[j]])
                (same if pa == pb else diff).append(c)
    same, diff = np.array(same), np.array(diff)
    print(f"same person: n={len(same)} min={same.min():.3f} p5={np.percentile(same, 5):.3f} median={np.median(same):.3f}")
    print(f"different:   n={len(diff)} max={diff.max():.3f} p99={np.percentile(diff, 99):.3f} median={np.median(diff):.3f}")


if __name__ == "__main__":
    main()
