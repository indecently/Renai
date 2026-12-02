package com.birkneo.Renai.ai.images

import com.google.mediapipe.tasks.vision.imagegenerator.CompatibleImageGeneratorOptions
import com.google.mediapipe.tasks.vision.imagegenerator.proto.ImageGeneratorGraphOptionsProto.ImageGeneratorGraphOptions
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalImageModelArchiveTest {

    @Test
    fun compatibleOptionsBuildAnyProtoWithProtobufLiteRuntime() {
        val modelDir = "/data/user/0/com.birkneo.Renai/files/image-generation/sd15_bins"
        val options = CompatibleImageGeneratorOptions(modelDir)

        val anyProto = options.convertToAnyProto()

        assertEquals(
            "type.googleapis.com/mediapipe.tasks.vision.image_generator.proto.ImageGeneratorGraphOptions",
            anyProto.typeUrl
        )
        assertTrue(anyProto.value.size() > 0)

        val graphOptions = ImageGeneratorGraphOptions.parseFrom(anyProto.value)
        assertEquals(modelDir, graphOptions.text2ImageModelDirectory)
        assertEquals(modelDir, graphOptions.stableDiffusionIterateOptions.fileFolder)
        assertEquals(
            CompatibleImageGeneratorOptions.DEFAULT_OUTPUT_WIDTH,
            graphOptions.stableDiffusionIterateOptions.outputImageWidth
        )
        assertEquals(
            CompatibleImageGeneratorOptions.DEFAULT_OUTPUT_HEIGHT,
            graphOptions.stableDiffusionIterateOptions.outputImageHeight
        )
    }

    @Test
    fun extractsAndRecognizesMediaPipeModelDirectory() = runBlocking {
        val root = Files.createTempDirectory("renai-image-model-").toFile()
        try {
            val archive = File(root, "model.zip")
            createZip(archive, mapOf(
                "sd15_bins/bpe_simple_vocab_16e6.txt" to "tokenizer".toByteArray(),
                "sd15_bins/unet/weights.bin" to byteArrayOf(1, 2, 3)
            ))
            val destination = File(root, "unpacked")

            extractImageModelArchiveSafely(archive, destination)

            assertTrue(isMediaPipeImageModelDirectoryValid(File(destination, "sd15_bins")))
            assertEquals("tokenizer", File(destination, "sd15_bins/bpe_simple_vocab_16e6.txt").readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsZipSlipEntriesWithoutWritingOutsideDestination() = runBlocking {
        val root = Files.createTempDirectory("renai-image-model-slip-").toFile()
        try {
            val archive = File(root, "malicious.zip")
            createZip(archive, mapOf("../escaped.bin" to byteArrayOf(1)))
            val destination = File(root, "unpacked")

            val failure = runCatching { extractImageModelArchiveSafely(archive, destination) }.exceptionOrNull()

            assertTrue(failure is IllegalArgumentException)
            assertFalse(File(root, "escaped.bin").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsIncompleteModelDirectory() {
        val root = Files.createTempDirectory("renai-image-model-invalid-").toFile()
        try {
            File(root, "weights.bin").writeBytes(byteArrayOf(1))

            assertFalse(isMediaPipeImageModelDirectoryValid(root))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun createZip(file: File, entries: Map<String, ByteArray>) {
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }
}
