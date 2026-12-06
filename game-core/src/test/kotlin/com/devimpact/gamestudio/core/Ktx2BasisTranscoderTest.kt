package com.devimpact.gamestudio.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Ktx2BasisTranscoderTest {
    @Test
    fun recognizesKtx2IdentifierWithoutLoadingNativeLibrary() {
        val identifier = byteArrayOf(
            0xAB.toByte(), 0x4B, 0x54, 0x58, 0x20, 0x32, 0x30, 0xBB.toByte(),
            0x0D, 0x0A, 0x1A, 0x0A
        )
        assertTrue(Ktx2BasisTranscoder.isKtx2(identifier))
        assertFalse(Ktx2BasisTranscoder.isKtx2("not-a-ktx2".toByteArray()))
        assertFalse(Ktx2BasisTranscoder.isKtx2(identifier.copyOf(11)))
    }
}
