package com.prince.clearit.domain.model

/** A file the reader can open. [uri] is a content:// URI string (never a file path). */
data class ReaderTarget(val uri: String, val name: String, val mime: String?)

data class Bookmark(val id: Long, val position: Long, val label: String)
