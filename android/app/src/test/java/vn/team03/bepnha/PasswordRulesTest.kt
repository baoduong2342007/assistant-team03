package vn.team03.bepnha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordRulesTest {
    private fun met(password: String) = PasswordRules.checks(password).map { it.second }

    @Test fun eachRuleIsCheckedOnItsOwn() {
        // length, lower, upper, digit
        assertEquals(listOf(false, false, false, false), met(""))
        assertEquals(listOf(false, true, false, false), met("abc"))
        assertEquals(listOf(false, false, true, false), met("ABC"))
        assertEquals(listOf(false, false, false, true), met("123"))
        assertEquals(listOf(true, true, false, false), met("abcdefgh"))
        assertEquals(listOf(true, true, true, true), met("Matkhau123"))
    }

    @Test fun vietnameseLettersCountAsLowerAndUpperCase() {
        assertEquals(listOf(true, true, true, true), met("Mậtkhẩu1"))
        assertEquals(listOf(true, true, true, false), met("ĐẶCBIỆTđẹp"))
    }

    @Test fun onlyAllFourRulesMakeAStrongPassword() {
        assertTrue(PasswordRules.isStrong("Matkhau123"))
        assertFalse(PasswordRules.isStrong("matkhau123"))
        assertFalse(PasswordRules.isStrong("MATKHAU123"))
        assertFalse(PasswordRules.isStrong("Matkhauabc"))
        assertFalse(PasswordRules.isStrong("Mk1"))
    }
}
