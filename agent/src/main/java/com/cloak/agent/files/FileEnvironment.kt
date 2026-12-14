package com.cloak.agent.files

import com.cloak.agent.data.local.dao.FileIndexDao

/**
 * Everything the file tools need, created once by the dependency container and
 * handed to tools through AndroidToolContext.
 */
class FileEnvironment(
    val docs: SafDocuments,
    val folders: GrantedFolderManager,
    val guard: FileAccessGuard,
    val indexer: FileIndexer,
    val search: FileSearch,
    val reader: DocumentReader,
    val trash: TrashStore,
    val indexDao: FileIndexDao,
)
