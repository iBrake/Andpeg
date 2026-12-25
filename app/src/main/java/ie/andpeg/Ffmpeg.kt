package ie.andpeg

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.IOException

/**
 * Runs the ffmpeg and ffprobe command-line programs that are bundled with the
 * app. They're the ordinary programs, taking the same options as on a PC.
 *
 * Two Android quirks are dealt with here:
 *
 *  - Android only lets an app run programs that were installed with it as
 *    "native libraries", which must be named lib*.so. So ffmpeg is really
 *    app/src/main/jniLibs/arm64-v8a/libffmpeg.so.
 *
 *  - The file picker doesn't give us a path, only an already-open file. We hand
 *    that to ffmpeg as its standard input, and tell it to read from there with
 *    "-fd 0 -i fd:". Unlike a normal pipe, it can still jump around the file.
 */
object Ffmpeg {
    private const val TAG = "Andpeg"

    class FfmpegException(message: String) : IOException(message)

    /** Everything we need to know about the picked video. Slow: not for the UI thread. */
    fun probe(context: Context, pickedUri: Uri): VideoInfo {
        var name = "Video"
        var size = 0L
        context.contentResolver.query(pickedUri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameColumn >= 0) name = cursor.getString(nameColumn) ?: name
                if (sizeColumn >= 0) size = cursor.getLong(sizeColumn)
            }
        }

        val uri = makeSeekable(context, pickedUri)
        val json = open(context, uri).use { input ->
            if (size <= 0) size = input.statSize
            val process = start(
                context, "ffprobe",
                listOf(
                    "-v", "error", "-of", "json", "-show_format", "-show_streams",
                    "-fd", "0", "-i", "fd:"
                ),
                input.fileDescriptor
            )
            val output = process.inputStream.bufferedReader().readText()
            if (process.waitFor() != 0) throw FfmpegException(lastError(context))
            output
        }
        val details = parseProbe(json) ?: throw FfmpegException("There's no video in this file.")
        return VideoInfo(name, size, details, uri)
    }

    /**
     * Runs ffmpeg and waits for it to finish. [onProgress] gets how far through
     * the output it is, in milliseconds; [onStarted] gets the running program,
     * so it can be stopped early.
     */
    fun run(
        context: Context,
        input: Uri,
        args: List<String>,
        onStarted: (Process) -> Unit,
        onProgress: (Long) -> Unit
    ) {
        Log.i(TAG, "ffmpeg " + args.joinToString(" "))
        open(context, input).use { file ->
            val process = start(context, "ffmpeg", args, file.fileDescriptor)
            onStarted(process)
            // "-progress pipe:1" makes ffmpeg print lines like "out_time_us=1234000".
            process.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (line.startsWith("out_time_us=")) {
                        line.substringAfter('=').toLongOrNull()?.let { onProgress(it / 1000) }
                    }
                }
            }
            if (process.waitFor() != 0) throw FfmpegException(lastError(context))
        }
    }

    // Only one start at a time, as it borrows the app's own standard input.
    @Synchronized
    private fun start(
        context: Context, program: String, args: List<String>, input: FileDescriptor
    ): Process {
        val path = File(context.applicationInfo.nativeLibraryDir, "lib$program.so").path
        val builder = ProcessBuilder(listOf(path) + args)
            .directory(context.cacheDir)
            .redirectInput(ProcessBuilder.Redirect.INHERIT)
            .redirectError(errorLog(context))

        // Make the video our own standard input (number 0) for a moment, so the
        // new program inherits it, then put "nothing" back.
        Os.lseek(input, 0, OsConstants.SEEK_SET)
        Os.dup2(input, 0)
        try {
            return builder.start()
        } finally {
            FileInputStream("/dev/null").use { Os.dup2(it.fd, 0) }
        }
    }

    private fun open(context: Context, uri: Uri): ParcelFileDescriptor =
        context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw FfmpegException("Couldn't open the video.")

    /**
     * Some apps (cloud storage, mostly) offer videos as a one-way stream, but
     * ffmpeg needs to jump around the file. If so, download it to our cache
     * first and use that copy instead.
     */
    private fun makeSeekable(context: Context, uri: Uri): Uri {
        val copy = File(context.cacheDir, "input")
        copy.delete()
        open(context, uri).use { input ->
            if (OsConstants.S_ISREG(Os.fstat(input.fileDescriptor).st_mode)) return uri
            FileInputStream(input.fileDescriptor).use { from ->
                copy.outputStream().use { to -> from.copyTo(to) }
            }
        }
        return Uri.fromFile(copy)
    }

    private fun errorLog(context: Context) = File(context.cacheDir, "ffmpeg.log")

    /** The last thing ffmpeg complained about. */
    private fun lastError(context: Context): String {
        val log = runCatching { errorLog(context).readText().trim() }.getOrDefault("")
        Log.w(TAG, "ffmpeg failed:\n$log")
        return log.lines().last().removePrefix("fd:: ").ifBlank { "ffmpeg stopped unexpectedly." }
    }
}
