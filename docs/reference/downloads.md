# Reference downloads — YMusic

Evidence: dex string tables (SQL DDL is stored verbatim), the native library list, and the download
service/UI class names.

---

## 1. Components — CONFIRMED

```
com.kapp.youtube.java.services.PluginDownloadService
com.kapp.youtube.java.services.TaskManagerService
com.kapp.youtube.ui.yt.download.DownloadOptionFragment
com.kapp.youtube.ui.yt.download.DownloadOptionTransparentActivity
com.kapp.youtube.ui.yt.download.multiple.MultipleDownloadActivity
com.kapp.youtube.ui.yt.download.model.TaskData / HeaderData
com.kapp.youtube.java.screens.downloads.*
```

Downloading is a *plugin* service separate from playback, driven by a persistent task manager —
the same isolation our spec requires.

## 2. Persistence — CONFIRMED

Three tables read verbatim out of the dex:

```sql
CREATE TABLE FormatInfos (
  _id INTEGER PRIMARY KEY AUTOINCREMENT, format_info_id TEXT NOT NULL, format_tag TEXT,
  quality TEXT, media_id TEXT, has_video_stream INTEGER, video_width INTEGER, video_height INTEGER,
  video_codec TEXT, video_codec_extra TEXT, video_bitrate INTEGER, video_frame_rate INTEGER,
  has_audio_stream INTEGER, audio_codec TEXT, audio_encoding_extra TEXT, audio_bitrate INTEGER,
  has_image_stream INTEGER, image_width INTEGER, image_height INTEGER,
  has_subtitle_stream INTEGER, subtitle_language_code TEXT,
  container_format TEXT, container_format_extra TEXT, total_bitrate INTEGER,
  file_extension TEXT NOT NULL, mime_type TEXT,
  UNIQUE (format_info_id) ON CONFLICT REPLACE);

CREATE TABLE ConversionTasks (
  _id INTEGER PRIMARY KEY AUTOINCREMENT, conversion_id TEXT NOT NULL,
  hacked_download_id TEXT NOT NULL, convert_to TEXT NOT NULL, output_bitrate INTEGER,
  output_quality REAL, last_conversion_error TEXT, direct_convert INTEGER,
  UNIQUE (conversion_id) ON CONFLICT REPLACE,
  FOREIGN KEY(hacked_download_id) REFERENCES HackedDownloads(hacked_download_id));
```

Two observations that matter for our design:

- Conversion is a **separate persisted task** with its own retry error column, not a step inlined
  into the download. A download can complete while its conversion is still pending or failing.
- `direct_convert` distinguishes stream-copy from a real transcode.

## 3. Segment cache — CONFIRMED

Playback and download share a segment store keyed by `(itag, lmt, seg_index)`:

```sql
PRIMARY KEY(itag, lmt, seg_index)
CREATE INDEX idx_0 ON segments(itag, lmt, start_ms);
CREATE INDEX idx_1 ON segments(itag, lmt, end_ms);
CREATE INDEX idx_2 ON segments(itag, lmt, seg_index);
UPDATE segments SET download_time = ? WHERE itag = ? AND lmt = ?
```

`lmt` (last-modified-time) is part of the key, so a re-issued URL for the same itag invalidates
cleanly instead of mixing segments from two different encodings. Worth copying if we ever cache
segments.

## 4. ffmpeg — CONFIRMED

`lib/arm64-v8a/libffmpeg.so` is 2.6 MB. A duration/bitrate parser regex is present:

```
^\s*Duration: ([^,]+), start: ([^,]+), bitrate: ([\d\.]+)
```

i.e. ffmpeg is invoked and its **stderr banner is parsed**. `libffmpeg.so` ships only for arm64;
armeabi-v7a gets `libnative_functions.so` without it, so conversion is arm64-only in this build.

## 5. Streaming protocol — CONFIRMED

The download path speaks the same UMP/SABR protocol as playback:

```
Sabr download start / progress / skip / error
Sabr - received zero segments      Sabr buffer backoff
Parse ump media header failure     decode ump redirect message failed
Invalid sabr redirect url          Parse sabr next request policy failure
X-Response-Itag, X-Head-Seqnum, X-Segment-Lmt, X-Sequence-Num, X-Head-Time-Millis
```

## 6. What HakaiMusic does instead

| Concern | Decision |
|---|---|
| Container muxing | Prefer a **progressive audio-only** format from the resolved player response, so nothing needs muxing. |
| Remux when unavoidable | Platform `MediaMuxer` first. |
| ffmpeg | Not shipped in 1.0. Adding a 2.6 MB native blob for a case we have not proven we hit is not justified, and the upstream `ffmpeg-kit` distribution is discontinued. If a real case appears, it gets reported, not silently dropped. |
| Conversion as a separate task | Adopted — the download record and any post-processing step are separate rows so either can retry independently. |
| Segment cache keyed by `(itag, lmt, index)` | Adopted as the key design if segmented download is ever needed; **not** implemented in 1.0. |
| SABR/UMP | Out of scope for 1.0. |
| Storage | Finished songs go to `Music/HakaiMusic` through MediaStore, as AAC in `.m4a` so other players open them. Android 9 and older write the folder directly when allowed, else keep the file in the app folder. Partials stay private. |
