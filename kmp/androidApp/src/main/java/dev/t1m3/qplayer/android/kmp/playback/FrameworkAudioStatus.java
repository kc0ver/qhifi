package dev.t1m3.qplayer.android.kmp.playback;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;

import dev.t1m3.qplayer.audio.AudioOutputDevice;
import dev.t1m3.qplayer.audio.AudioOutputStatus;
import dev.t1m3.qplayer.audio.HifiOutputMode;
import dev.t1m3.qplayer.i18n.I18n;
import dev.t1m3.qplayer.util.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Reports the Android system route and probes the original source off the player thread. */
final class FrameworkAudioStatus {
    private final Context appContext;
    private final AudioManager audioManager;
    private final Object probeLock = new Object();
    private String probedSource;
    private String probeFailedFor;
    private String probedEncoding = "";
    private int probedSampleRate;
    private int probedBitDepth;

    FrameworkAudioStatus(Context appContext, AudioManager audioManager) {
        this.appContext = appContext;
        this.audioManager = audioManager;
    }

    List<AudioOutputDevice> outputDevices() {
        List<AudioOutputDevice> out = new ArrayList<>();
        // Automatic is always first and always available, even with no USB DAC
        // attached — it is what the picker falls back to.
        AudioDeviceInfo active = AndroidHifiProbe.activeOutput(audioManager);
        String activeId = active != null ? String.valueOf(active.getId()) : "";
        out.add(new AudioOutputDevice("", I18n.tr("settings.hifiOutputDevice.auto"),
                AndroidHifiProbe.routeTypeOf(active),
                AndroidHifiProbe.bitPerfectCapable(active)));
        for (AudioDeviceInfo device : AndroidHifiProbe.outputs(audioManager)) {
            String routeType = AndroidHifiProbe.routeTypeOf(device);
            if (routeType == null) continue;   // remote submix, HDMI, no output route at all
            String id = String.valueOf(device.getId());
            if (id.equals(activeId)) continue; // already offered as the automatic entry
            out.add(new AudioOutputDevice(id, AndroidHifiProbe.productName(device), routeType,
                    AndroidHifiProbe.bitPerfectCapable(device)));
        }
        return out;
    }

    AudioOutputStatus outputStatus(String source, Map<String, String> headers) {
        AudioDeviceInfo active = AndroidHifiProbe.activeOutput(audioManager);
        probeSourceFormat(source, headers);
        String sourceEncoding;
        int sourceRate;
        int sourceDepth;
        synchronized (probeLock) {
            sourceEncoding = probedEncoding;
            sourceRate = probedSampleRate;
            sourceDepth = probedBitDepth;
        }
        int outputRate = AndroidHifiProbe.mixRate(audioManager);
        int outputDepth = AndroidHifiProbe.MIXER_BIT_DEPTH;
        // The USB exclusive driver is what can be bit-perfect; Media3 → AudioFlinger
        // never is, but its availability still tells the chain card what this device
        // could do with the switch on.
        boolean bitPerfectSupported = !AndroidHifiProbe.usbOutputs(audioManager).isEmpty();
        // Media3 → AudioFlinger always re-encodes to the framework's PCM
        // format, so the source counts as resampled whenever it had to be
        // converted in rate or in depth.
        boolean resampled = (sourceRate > 0 && sourceRate != outputRate)
                || sourceDepth > outputDepth;
        return new AudioOutputStatus(
                active != null ? String.valueOf(active.getId()) : "",
                active != null ? AndroidHifiProbe.productName(active)
                        : I18n.tr("settings.hifiOutputDevice.auto"),
                AndroidHifiProbe.routeTypeOf(active),
                sourceEncoding, sourceRate, sourceDepth,
                "PCM", outputRate, outputDepth,
                resampled, bitPerfectSupported, false,
                bitPerfectSupported ? "" : I18n.tr("settings.hifiChain.reason.usbRequired"),
                HifiOutputMode.SYSTEM, HifiOutputMode.SYSTEM,
                AudioOutputStatus.EXCLUSIVE_NONE, "", "software");
    }

    boolean sourceFormatPending(String src) {
        if (src == null || src.isEmpty()) return false;
        if (!src.startsWith("http://") && !src.startsWith("https://")) return false;
        synchronized (probeLock) {
            // A cached source has already been read: only the one
            // {@link #outputStatus()} is about to read is pending. A read that
            // already failed is not "pending" either — the row shows "not known"
            // and the next refresh retries quietly (see probeSourceFormat).
            return !src.equals(probedSource) && !src.equals(probeFailedFor);
        }
    }

    private void probeSourceFormat(String src, Map<String, String> headers) {
        synchronized (probeLock) {
            if (src == null || src.isEmpty()) {
                probedSource = null;
                probedEncoding = "";
                probedSampleRate = 0;
                probedBitDepth = 0;
                return;
            }
            if (src.equals(probedSource)) return;
            boolean network = src.startsWith("http://") || src.startsWith("https://");

            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            boolean failed = false;
            try {
                if (src.startsWith("content://")) {
                    retriever.setDataSource(appContext, Uri.parse(src));
                } else if (network && headers != null && !headers.isEmpty()) {
                    // The same request the player made, headers included: a CDN that
                    // needs the credentials refuses a bare one.
                    retriever.setDataSource(src, headers);
                } else {
                    // A plain url (the unblock fallback hands out bare ones) is read
                    // the same way the player read it — without headers.
                    retriever.setDataSource(src);
                }
                probedEncoding = AndroidHifiProbe.encodingLabel(
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE));
                // Rate and depth arrived with Android 12; older platforms can
                // only be told the codec, which is what an empty pair means.
                if (Build.VERSION.SDK_INT >= 31) {
                    probedSampleRate = AndroidHifiProbe.intMetadata(retriever,
                            MediaMetadataRetriever.METADATA_KEY_SAMPLERATE);
                    probedBitDepth = AndroidHifiProbe.intMetadata(retriever,
                            MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE);
                }
                Logger.info("hifi source probe done: enc={} rate={} depth={}",
                        probedEncoding, probedSampleRate, probedBitDepth);
            } catch (Throwable e) {
                failed = true;
                Logger.warn("hifi source probe failed: {}", e.toString());
            } finally {
                try {
                    retriever.release();
                } catch (Throwable ignored) {
                }
            }
            // Only a successful read is cached. A failed one (a cache file still
            // being written reads as empty, a stream the host refuses) is left
            // un-cached so the next refresh retries — but it is recorded as failed
            // so the row shows "not known" instead of "reading" in the meantime.
            if (failed) {
                probedSource = null;
                probeFailedFor = src;
                probedEncoding = "";
                probedSampleRate = 0;
                probedBitDepth = 0;
            } else {
                probedSource = src;
                probeFailedFor = "";
            }
        }
    }
}
