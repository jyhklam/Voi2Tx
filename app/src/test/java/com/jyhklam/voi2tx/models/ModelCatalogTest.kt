package com.jyhklam.voi2tx.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ModelCatalogTest {
    @Test
    fun speakerModelsArePinned() {
        val seg = assertNotNullModel("pyannote-segmentation-3-0")
        assertEquals(ModelTask.SPEAKER_SEGMENTATION, seg.task)
        assertEquals(
            "https://huggingface.co/csukuangfj/sherpa-onnx-pyannote-segmentation-3-0/resolve/9403a6902bb58e3d5ae8c7e77c3422de279db2e0/model.onnx",
            seg.file.trustedDownloadUri,
        )
        assertEquals(5_992_913L, seg.file.bytes)
        assertEquals("220ad67ca923bef2fa91f2390c786097bf305bceb5e261d4af67b38e938e1079", seg.file.sha256)
        assertEquals("MIT", seg.licenseId)

        val voice = assertNotNullModel("campplus-zh-en-advanced")
        assertEquals(ModelTask.SPEAKER_VOICE, voice.task)
        assertEquals(
            "https://huggingface.co/csukuangfj/speaker-embedding-models/resolve/7829dca2f727a909e19d85983779c16db91a8f98/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
            voice.file.trustedDownloadUri,
        )
        assertEquals(28_281_165L, voice.file.bytes)
        assertEquals("53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b", voice.file.sha256)
        assertEquals("Apache-2.0", voice.licenseId)
        assertEquals(192, voice.embeddingDimension)

        listOf(seg, voice).forEach {
            assertEquals("sherpa-onnx", it.requiredRuntimeId)
            assertEquals(listOf("arm64-v8a"), it.abis)
        }
        assertEquals("1.13.8", ModelCatalog.SHERPA_RUNTIME_VERSION)
    }

    private fun assertNotNullModel(id: String): CatalogModel {
        val m = ModelCatalog.all.firstOrNull { it.modelId == id }
        assertNotNull("missing $id", m)
        return m!!
    }
}
