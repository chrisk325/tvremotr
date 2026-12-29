package dev.tvremotr.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IdentityTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `certificate is valid and self-signed`() {
        val certificate = Identity.create("TV Remotr").certificate
        certificate.checkValidity()
        certificate.verify(certificate.publicKey)
        assertEquals("CN=TV Remotr", certificate.subjectX500Principal.name)
        assertEquals(3, certificate.version)
    }

    @Test
    fun `identity survives a restart, because TVs remember it`() {
        val first = Identity.loadOrCreate(folder.root, "TV Remotr")
        val second = Identity.loadOrCreate(folder.root, "TV Remotr")
        assertArrayEquals(first.certificate.encoded, second.certificate.encoded)
        assertArrayEquals(first.privateKey.encoded, second.privateKey.encoded)
    }

    @Test
    fun `two phones have different names`() {
        val one = Identity.loadOrCreate(folder.newFolder(), "TV Remotr").certificate
        val other = Identity.loadOrCreate(folder.newFolder(), "TV Remotr").certificate
        assertNotEquals(one.subjectX500Principal, other.subjectX500Principal)
    }
}
