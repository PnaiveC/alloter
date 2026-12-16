package dev.alloter.app

internal data class IssueProgress(val issued: Int, val total: Int) {
    val complete get() = total > 0 && issued == total
}

internal fun List<Distribution>.issueProgress() = IssueProgress(count { it.issuedOn != null }, size)
