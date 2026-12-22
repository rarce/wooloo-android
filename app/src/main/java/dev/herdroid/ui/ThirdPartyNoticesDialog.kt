package dev.herdroid.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val ownDocuments = listOf(
    "App license (MIT)" to "legal/LICENSE.txt",
    "Atkinson font license" to "licenses/atkinson-hyperlegible-OFL.txt",
    "Third-party inventory" to "legal/dependencies.txt",
)

/**
 * Every license and notice, bundled with the app. Each original one is read separately, without laying
 * out a megabyte of text at once. [list] keeps the place while one of them is open.
 */
@Composable
internal fun LicensesDialog(
    onOpen: (String, String) -> Unit,
    onDismiss: () -> Unit,
    list: LazyListState = rememberLazyListState(),
) {
    val context = LocalContext.current
    val entries = remember {
        context.assets.open("legal/third-party/index.json").bufferedReader().use { reader ->
            Json.parseToJsonElement(reader.readText()).jsonArray.map {
                it.jsonObject.getValue("title").jsonPrimitive.content to
                    it.jsonObject.getValue("path").jsonPrimitive.content
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Licenses") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp), state = list) {
                documents(ownDocuments, onOpen)
                item(key = "notices") {
                    Text("Third-party notices", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleSmall)
                }
                documents(entries, onOpen)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun LazyListScope.documents(entries: List<Pair<String, String>>, onOpen: (String, String) -> Unit) =
    items(entries, key = { it.second }) { (title, path) ->
        ListItem(
            modifier = Modifier.clickable { onOpen(title, path) },
            headlineContent = { Text(title) },
        )
    }
