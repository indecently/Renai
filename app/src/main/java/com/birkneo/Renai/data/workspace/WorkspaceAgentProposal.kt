package com.birkneo.Renai.data.workspace

/** A review-first workspace edit that has not yet been accepted or discarded. */
data class WorkspaceAgentProposal(
    val path: String,
    val content: String = "",
    val isDelete: Boolean = false,
    val isNewFile: Boolean = false,
    /** SHA-256 of the file contents the agent reviewed before staging this proposal. */
    val baseContentHash: String? = null
)
