package io.github.xnick417x.hatch.app

import kotlinx.serialization.Serializable

@Serializable data object OnboardingRoute

@Serializable data object HomeRoute

// A null path opens the folder the browser was in last.
@Serializable data class BrowseRoute(val path: String? = null)

@Serializable data class ArchiveRoute(val path: String)

@Serializable data class TasksRoute(val highlight: Long? = null)

@Serializable data object SettingsRoute

@Serializable data object LicensesRoute

@Serializable data class SearchRoute(val root: String)

@Serializable data object TrashRoute

@Serializable data class AppFolderRoute(val treeUri: String, val label: String)

@Serializable data object NetworkRoute

@Serializable data class RemoteFolderRoute(val serverId: String)
