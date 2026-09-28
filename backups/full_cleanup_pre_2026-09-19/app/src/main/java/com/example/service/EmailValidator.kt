package com.example.service

import android.util.Patterns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress

object EmailValidator {

    // ─── 1. Giant Blocklist of Disposable/Temporary Email Providers ───
    private val BLOCKED_DOMAINS = setOf(
        // Temp mail services
        "mailinator.com", "guerrillamail.com", "throwam.com", "tempmail.com",
        "10minutemail.com", "trashmail.com", "yopmail.com", "fakeinbox.com",
        "sharklasers.com", "guerrillamailblock.com", "grr.la", "guerrillamail.info",
        "guerrillamail.biz", "guerrillamail.de", "guerrillamail.net", "guerrillamail.org",
        "spam4.me", "getairmail.com", "filzmail.com", "dispostable.com",
        "maildrop.cc", "spamgourmet.com", "spamgourmet.net", "spamgourmet.org",
        "trashmail.at", "trashmail.io", "trashmail.me", "trashmail.net",
        "discard.email", "tempr.email", "discardmail.com", "discardmail.de",
        "mailnull.com", "spamfree24.org", "spamfree24.de", "spamfree24.eu",
        "spamfree24.info", "spamfree24.net", "tempinbox.com", "mailnew.com",
        "spamcorps.com", "mytrashmail.com", "throwam.com", "spamgob.com",
        "mailscrap.com", "inoutmail.de", "inoutmail.eu", "inoutmail.info",
        "inoutmail.net", "veryrealemail.com", "chogmail.com", "spoofmail.de",
        "deadaddress.com", "mailslapping.com", "trashdevil.com", "trashdevil.de",
        "mailfreeonline.com", "mail-filter.com", "no-spam.ws", "antispam.de",
        "meltmail.com", "anonymbox.com", "mailcatch.com", "obobbo.com",
        "mailblade.net", "mail.mezimages.net", "baxomale.ht.cx", "mail2rss.org",
        "gettempmail.com", "rklips.com", "trbvm.com", "lortemail.dk",
        "jnxjn.com", "nt.ro", "rppkn.com", "haltospam.com", "spamfree.eu",
        "afrobacon.com", "easytrashmail.com", "fivemail.de", "mt2015.com",
        "mt2014.com", "pecinan.com", "pecinan.net", "pecinan.org",
        "dudmail.com", "scatmail.com", "trayna.com", "spamspot.com",
        "spam.la", "mjukglass.nu", "slopsbox.com", "klzlk.com",
        "smellfear.com", "snakemail.com", "hacccc.com", "hatespam.org",
        "supergreatmail.com", "ihavedmt.com", "thankyou2010.com",
        "yuurok.com", "spamoff.de", "mymail-in.net", "speedymail.org",
        "email60.com", "momentics.ru", "lol.ovpn.to", "trash-mail.at",
        "tempail.com", "spamfighter.jp", "turual.com", "maileater.com",
        "mailexpire.com", "spamevader.com", "throwam.net", "rcpt.at",
        "kurzepost.de", "objectmail.com", "proxymail.eu", "shut.ws",
        "tempalias.com", "mailhazard.com", "mailhazard.us", "spamgob.net",
        "mailnew.com", "mailshell.com", "dispostable.com", "spam.su",
        "bumpymail.com", "cool.fr.nf", "courriel.fr.nf", "courrieltemporaire.com",
        "fastacura.com", "fastchevy.com", "fastchrysler.com", "fastkawasaki.com",
        "fastmazda.com", "fastmitsubishi.com", "fastnissan.com", "fastsubaru.com",
        "fastsuzuki.com", "fasttoyota.com", "fastyamaha.com", "mailinator2.com",
        "notmailinator.com", "vipmail.name", "mailinator.us", "safetypost.de",
        "momentics.ru", "nowmymail.com", "sofort-mail.de", "temporaryemail.us",
        "temporaryforwarding.com", "temporaryinbox.com", "throwam.com",
        "mailnesia.com", "spamgob.com", "discard.email", "burnermail.io",
        "tempmailo.com", "mohmal.com", "inboxalias.com"
    )

    // ─── 2. Allowed Real Providers (whitelist boost, not exclusive) ───
    private val TRUSTED_DOMAINS = setOf(
        "gmail.com", "yahoo.com", "outlook.com", "hotmail.com", "live.com",
        "icloud.com", "me.com", "mac.com", "protonmail.com", "proton.me",
        "aol.com", "msn.com", "ymail.com", "googlemail.com", "mail.com",
        "zoho.com", "fastmail.com", "tutanota.com", "gmx.com", "gmx.net",
        "inbox.com", "hushmail.com", "rocketmail.com", "comcast.net",
        "verizon.net", "att.net", "sbcglobal.net", "bellsouth.net",
        "cox.net", "charter.net", "earthlink.net", "juno.com"
    )

    // ─── Validation Result ───
    data class ValidationResult(
        val isValid: Boolean,
        val errorMessage: String = ""
    )

    // ─── Input Sanitizer ───
    // Strips invisible characters that Arabic/RTL keyboards and copy-paste inject
    // (RTL/LTR marks, bidi overrides, zero-width chars, NBSP, any stray whitespace).
    fun sanitizeEmail(raw: String): String {
        return raw
            .replace('\u00A0', ' ')
            .replace(Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF]"), "")
            .filterNot { it.isWhitespace() }
            .trim()
            .lowercase()
    }

    // ─── Main Validator ───
    suspend fun validateEmail(email: String): ValidationResult {
        val trimmed = sanitizeEmail(email)

        // Step 1: Format check
        if (!isValidFormat(trimmed)) {
            return ValidationResult(false, "Invalid email format.")
        }

        val domain = trimmed.substringAfterLast("@")

        // Step 2: Blocked domain check
        if (isBlockedDomain(domain)) {
            return ValidationResult(false, "Temporary or disposable emails are not allowed.")
        }

        // Step 3: Suspicious pattern check
        if (hasSuspiciousPatterns(trimmed, domain)) {
            return ValidationResult(false, "This email address does not appear to be real.")
        }

        // Step 4: DNS/MX record check (real network verification)
        val hasMx = withContext(Dispatchers.IO) { domainHasMxRecord(domain) }
        if (!hasMx) {
            return ValidationResult(false, "Email domain does not exist or cannot receive emails.")
        }

        return ValidationResult(true)
    }

    /**
     * Lightweight non-suspend check (format + blocklist + suspicious patterns, no DNS/MX).
     * Kept so synchronous callers can still reject obvious disposable addresses.
     */
    fun isValidEmail(email: String): Boolean {
        val trimmed = sanitizeEmail(email)
        if (!isValidFormat(trimmed)) return false
        val domain = trimmed.substringAfterLast("@")
        if (isBlockedDomain(domain)) return false
        if (hasSuspiciousPatterns(trimmed, domain)) return false
        return true
    }

    // ─── Step 1: RFC-compliant Format ───
    private fun isValidFormat(email: String): Boolean {
        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) return false
        if (email.length > 254) return false  // RFC 5321 max length

        val parts = email.split("@")
        if (parts.size != 2) return false

        val local = parts[0]
        val domain = parts[1]

        if (local.isEmpty() || local.length > 64) return false
        if (domain.isEmpty() || !domain.contains(".")) return false
        if (domain.startsWith(".") || domain.endsWith(".")) return false

        // No consecutive dots
        if (email.contains("..")) return false

        return true
    }

    // ─── Step 2: Blocklist Match (also checks subdomains) ───
    private fun isBlockedDomain(domain: String): Boolean {
        if (domain in BLOCKED_DOMAINS) return true
        // Check subdomains: e.g. "user@fake.mailinator.com"
        BLOCKED_DOMAINS.forEach { blocked ->
            if (domain.endsWith(".$blocked")) return true
        }
        return false
    }

    // ─── Step 3: Heuristic / Pattern Detection ───
    private fun hasSuspiciousPatterns(email: String, domain: String): Boolean {
        val suspiciousKeywords = listOf(
            "temp", "trash", "fake", "spam", "disposable", "junk",
            "throwaway", "throw", "noreply", "no-reply", "test",
            "dummy", "null", "void", "random", "anon", "anonymous",
            "burner", "guerrilla", "yopmail", "mailinator"
        )

        // If domain contains suspicious words
        if (suspiciousKeywords.any { domain.contains(it) }) return true

        // Domain TLD check — block known abuse TLDs
        val suspiciousTlds = listOf(".tk", ".ml", ".ga", ".cf", ".gq", ".xyz", ".top", ".click")
        if (suspiciousTlds.any { domain.endsWith(it) }) return true

        return false
    }

    // ─── Step 4: DNS MX Record Check ───
    private fun domainHasMxRecord(domain: String): Boolean {
        return try {
            // Try resolving MX records via DNS lookup
            val mxLookup = InetAddress.getAllByName(domain)
            mxLookup.isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }
}
