# Speaker tuning

`tune.py` picks the thresholds in
`app/src/main/java/com/jyhklam/voi2tx/speakers/SpeakerTuning.kt`. It uses the same models and
sherpa-onnx version as the app, run on a computer (not the phone), against public meeting recordings
from the AMI corpus. The recordings are the single distant microphone, which is like a phone on the
table.

## What it measures

1. **Clustering threshold.** Each 10-minute window is diarized at several thresholds, and the number
   of speakers found is compared with the reference. Both sides count only speakers with at least
   20 s of speech in the window. Use the threshold whose counts best match the reference.
2. **Voice similarity of profiles.** These are the app's 60-second voice profiles. The script
   compares the same person in different windows with different people. This sets:
   - `LINK_THRESHOLD`, for joining windows;
   - `MATCH_THRESHOLD`, for naming a known person;
   - `SURE_THRESHOLD`, for when a match is sure enough to learn from.

## Run it

```bash
pip install sherpa-onnx==1.13.8 soundfile numpy pyarrow
```

Download the two models the app uses (see `models/ModelCatalog.kt` for the pinned URLs and SHA-256):

- `model.onnx`, the pyannote segmentation 3.0 model;
- `3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx`.

Download `sdm/test-00000-of-00003.parquet` from the Hugging Face dataset `diarizers-community/ami`.
Then run:

```bash
python3 -I -u tools/speakers/tune.py ami.parquet model.onnx 3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx 3 20
```

The arguments after the models are the number of meetings and the minutes of each meeting to use.
Each diarization of a 10-minute window takes about a minute on a laptop CPU.

The Chinese CallHome set is gated (it needs a Hugging Face login), so the values were tuned on
English meetings only. Check them against Chinese and mixed meetings on the phone; the plan's phone
checks cover this.
