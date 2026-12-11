package dev.toolbox.feature.text

import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.processing.TextOperation

val TextOperation.description: String
    get() =
        when (this) {
            TextOperation.COUNT -> "Count words, Unicode code points, lines and paragraphs."
            TextOperation.DIFF -> "Compare the lines of two texts and mark additions and deletions."
            TextOperation.CASE -> "Change case with locale-independent Unicode rules."
            TextOperation.REPLACE -> "Replace every non-overlapping, literal match."
            TextOperation.SORT -> "Sort whole lines in case-sensitive code-unit order."
            TextOperation.DEDUP -> "Keep the first occurrence of each exact line."
            TextOperation.TRIM -> "Remove whitespace from both ends of each line."
            TextOperation.NUMBER -> "Add numbered prefixes or remove existing numbered prefixes."
            TextOperation.WRAP ->
                "Break lines at a fixed character width, or join lines within each paragraph."
            TextOperation.JOIN_SPLIT -> "Join lines with a separator, or split at literal text."
            TextOperation.FREQUENCY -> "Count case-insensitive word occurrences."
            TextOperation.BASE64 -> "Encode or decode UTF-8 text using standard Base64."
            TextOperation.URL -> "Percent-encode or decode a UTF-8 URL component."
            TextOperation.NEWLINES -> "Convert all CRLF, LF and CR line endings."
            TextOperation.DELIMITER -> "Convert quoted, delimited text, including multiline fields."
            TextOperation.REGEX -> "Find matching text or replace matches with a regular expression."
            TextOperation.JSON -> "Check a JSON document or format its structure for reading."
            TextOperation.XML -> "Check and indent an XML document."
            TextOperation.YAML -> "Check or format a YAML document."
            TextOperation.MARKDOWN -> "Write Markdown with a live preview and export HTML or plain text."
            TextOperation.HTML -> "Convert local HTML to Markdown or readable plain text."
            TextOperation.ENCODING -> "Read text in a selected character encoding and save it using another."
            TextOperation.TABLE -> "Convert a table between CSV, TSV, JSON and an Excel workbook."
            TextOperation.EXTRACT_TABLE -> "Read columns from delimited or whitespace-separated text and export CSV."
            TextOperation.CLEAN_TABLE -> "Edit cells, remove rows or columns, and clean whitespace in CSV data."
            TextOperation.SUBTITLES -> "Create or edit timed plain-text cues, then export SRT or WebVTT."
        }

val textTools =
    ToolGroup(
        "text",
        "Text & data",
        TextOperation.entries.filter { it != TextOperation.SUBTITLES }.map {
            ToolEntry(it.title, ToolStatus.AVAILABLE, it.description, it.kind)
        },
    )
