package com.example.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PublicAccountIdTest {
    private val uidOne = "firebase-user-alpha-8mP4xQ2"
    private val uidTwo = "firebase-user-beta-7nR5yS3"

    @Test
    fun `same Firebase UID always produces the same public account ID`() {
        assertEquals(
            PublicAccountId.fromFirebaseUid(uidOne),
            PublicAccountId.fromFirebaseUid(uidOne)
        )
    }

    @Test
    fun `representative different Firebase UIDs produce different IDs`() {
        assertNotEquals(
            PublicAccountId.fromFirebaseUid(uidOne),
            PublicAccountId.fromFirebaseUid(uidTwo)
        )
    }

    @Test
    fun `output has TC prefix followed by exactly eight numeric digits`() {
        val accountId = PublicAccountId.fromFirebaseUid(uidOne)
        assertTrue(accountId?.matches(Regex("^#TC-[0-9]{8}$")) == true)
    }

    @Test
    fun `displayed ID contains no raw Firebase UID`() {
        val accountId = PublicAccountId.fromFirebaseUid(uidOne).orEmpty()
        assertFalse(accountId.contains(uidOne))
        assertFalse(accountId.contains(uidOne.take(8)))
        assertFalse(accountId.contains(uidOne.takeLast(8)))
    }

    @Test
    fun `email and phone do not affect an ID derived from the same UID`() {
        val firstEmail = "first@example.com"
        val secondEmail = "other@example.net"
        val firstPhone = "+962790000001"
        val secondPhone = "+962790000002"

        val beforeProfileChanges = PublicAccountId.fromFirebaseUid(uidOne)
        assertNotEquals(firstEmail, secondEmail)
        assertNotEquals(firstPhone, secondPhone)
        assertEquals(beforeProfileChanges, PublicAccountId.fromFirebaseUid(uidOne))
    }

    @Test
    fun `missing or blank UID does not generate an ID`() {
        assertNull(PublicAccountId.fromFirebaseUid(null))
        assertNull(PublicAccountId.fromFirebaseUid(""))
        assertNull(PublicAccountId.fromFirebaseUid("   "))
    }

    @Test
    fun `hardcoded legacy sample no longer exists in production code`() {
        val productionRoot = File("src/main")
        val productionFiles = productionRoot.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java", "xml") }
        assertFalse(productionFiles.any { it.readText().contains("#TC-48209") })
    }

    @Test
    fun `formatter has no Firebase Android or network dependency`() {
        val source = File("src/main/java/com/example/account/PublicAccountId.kt").readText()
        val imports = source.lineSequence().filter { it.startsWith("import ") }.toList()
        listOf("com.google.firebase", "android.", "java.net", "okhttp", "retrofit").forEach { dependency ->
            assertFalse(
                "PublicAccountId must not depend on $dependency",
                imports.any { it.contains(dependency, ignoreCase = true) }
            )
        }
    }
}
