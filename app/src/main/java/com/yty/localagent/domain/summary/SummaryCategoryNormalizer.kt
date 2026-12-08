package com.yty.localagent.domain.summary

/**
 * 模型偶尔把包裹、保险、账单等生活事务归到 work。这里用原文关键词做一次保守校正：
 * 只把 work/other 改成 personal，不覆盖 verification/marketing/spam；
 * 验证码/营销/垃圾一律不允许建议回复。
 */
object SummaryCategoryNormalizer {

    private val lifeHints = Regex(
        "(?i)" +
            "包裹|快递|配送|派送|取件|驿站|物流|" +
            "保险|保单|理赔|投保|" +
            "账单|缴费|水电|燃气|宽带|" +
            "医院|挂号|预约|体检|" +
            "colis|livraison|livrer|livré|delivery|parcel|shipment|courier|" +
            "assurance|insurance|mutuelle|sinistre|" +
            "facture|banque|paiement|billing|invoice|" +
            "rendez-vous|pharmacie|hôpital",
    )

    fun normalize(summary: ParsedSummary, source: String): ParsedSummary {
        if (summary.category == SummaryCategory.VERIFICATION ||
            summary.category == SummaryCategory.MARKETING ||
            summary.category == SummaryCategory.SPAM
        ) {
            return summary.copy(actionRequired = false)
        }

        val matchedLifeTopic = lifeHints.containsMatchIn(source)
        if (matchedLifeTopic &&
            (summary.category == SummaryCategory.WORK || summary.category == SummaryCategory.OTHER)
        ) {
            return summary.copy(category = SummaryCategory.PERSONAL)
        }

        return summary
    }
}
