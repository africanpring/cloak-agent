package com.cloak.agent.files

/** Typed file errors. Tools map these to stable tool error codes. */
enum class FileError {
    FILE_NOT_FOUND,
    FILE_EXISTS,
    PERMISSION_DENIED,
    OUTSIDE_GRANTED_TREE,
    UNSUPPORTED_TYPE,
    TOO_LARGE,
    INVALID_ARGUMENT,
    IO_ERROR,
}
