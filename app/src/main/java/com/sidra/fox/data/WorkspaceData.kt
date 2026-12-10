package com.sidra.fox.data

import java.util.UUID

data class PromptTemplate(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val description: String = "",
    val prompt: String,
    val category: String = "عام",
    val createdAt: Long = System.currentTimeMillis()
)

data class WorkspaceTask(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val details: String = "",
    val dueAt: Long? = null,
    val completed: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

data class WorkspaceNote(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val body: String,
    val updatedAt: Long = System.currentTimeMillis()
)

data class WorkspaceSnippet(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val language: String = "text",
    val code: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class WorkspaceActivity(
    val id: String = UUID.randomUUID().toString(),
    val action: String,
    val detail: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

data class WorkspaceData(
    val prompts: List<PromptTemplate> = emptyList(),
    val tasks: List<WorkspaceTask> = emptyList(),
    val notes: List<WorkspaceNote> = emptyList(),
    val snippets: List<WorkspaceSnippet> = emptyList(),
    val activities: List<WorkspaceActivity> = emptyList()
)
