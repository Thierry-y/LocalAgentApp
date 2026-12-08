package com.yty.localagent.domain.summary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SummaryCategoryNormalizerTest {

    @Test
    fun movesParcelDeliveryFromWorkToPersonal() {
        val summary = base(SummaryCategory.WORK)
        val normalized = SummaryCategoryNormalizer.normalize(
            summary,
            "Non livré. Votre colis sera déposé au point relais.",
        )

        assertEquals(SummaryCategory.PERSONAL, normalized.category)
    }

    @Test
    fun movesInsuranceFromWorkToPersonal() {
        val summary = base(SummaryCategory.WORK)
        val normalized = SummaryCategoryNormalizer.normalize(
            summary,
            "Votre attestation d'assurance mutuelle est disponible.",
        )

        assertEquals(SummaryCategory.PERSONAL, normalized.category)
    }

    @Test
    fun keepsRealWorkItemsAsWork() {
        val summary = base(SummaryCategory.WORK)
        val normalized = SummaryCategoryNormalizer.normalize(
            summary,
            "Réunion projet demain à 15h avec le client.",
        )

        assertEquals(SummaryCategory.WORK, normalized.category)
    }

    @Test
    fun verificationAndMarketingNeverNeedAReplies() {
        val verification = ParsedSummary(
            summary = "验证码 123456",
            keyPoints = emptyList(),
            actionRequired = true,
            deadline = null,
            category = SummaryCategory.VERIFICATION,
            urgency = SummaryUrgency.HIGH,
        )
        val marketing = verification.copy(category = SummaryCategory.MARKETING)

        assertFalse(SummaryCategoryNormalizer.normalize(verification, "code").actionRequired)
        assertFalse(SummaryCategoryNormalizer.normalize(marketing, "promo").actionRequired)
    }

    private fun base(category: SummaryCategory) = ParsedSummary(
        summary = "s",
        keyPoints = emptyList(),
        actionRequired = true,
        deadline = null,
        category = category,
        urgency = SummaryUrgency.MEDIUM,
    )
}
