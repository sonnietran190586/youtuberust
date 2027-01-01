package com.example.core

import com.example.core.vault.VaultPaths
import java.io.File

data class VideoFolder(val key: String, val name: String, val videos: List<DeviceMediaItem>)

/** Groups videos by the folder they are in on the phone; the folder with the newest video comes first. */
object LibraryFolders {
    fun group(videos: List<DeviceMediaItem>): List<VideoFolder> =
        videos
            .sortedByDescending { it.effectiveDateSec }
            .groupBy { it.filePath?.let { path -> File(path).parent } ?: it.folderName }
            .map { (key, items) -> VideoFolder(key, items.first().folderName, items) }

    const val VAULT_KEY = "ferro_vault"

    /**
     * The same, with the videos that left the Vault together first, so that they can go back together.
     * Ferro's own downloads return to its private folder and are known by [takenOutTasks] instead.
     */
    fun groupForVault(videos: List<DeviceMediaItem>, takenOutTasks: Set<Long>): List<VideoFolder> {
        val (fromVault, others) = videos.partition { video ->
            video.taskId?.let { it in takenOutTasks } ?: (video.filePath?.let(VaultPaths::relativeFolder) == VaultPaths.TAKEN_OUT)
        }
        val vaultFolder = VideoFolder(VAULT_KEY, VaultPaths.TAKEN_OUT_NAME, fromVault).takeIf { fromVault.isNotEmpty() }
        return listOfNotNull(vaultFolder) + group(others)
    }
}
