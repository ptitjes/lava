package io.github.ptitjes.lava.ui.identity.keyring

@OptIn(ExperimentalWasmJsInterop::class)
private fun triggerTextDownload(fileName: String, content: String): Boolean =
    js(
        """
        (function() {
            if (typeof document === 'undefined' || typeof Blob === 'undefined' || typeof URL === 'undefined') {
                return false;
            }
            var blob = new Blob([content], { type: 'application/json' });
            var url = URL.createObjectURL(blob);
            var a = document.createElement('a');
            a.href = url;
            a.download = fileName;
            document.body.appendChild(a);
            a.click();
            document.body.removeChild(a);
            URL.revokeObjectURL(url);
            return true;
        })()
        """,
    )

internal actual fun savePublicPersonaFile(
    suggestedFileName: String,
    content: String,
): String? =
    if (runCatching { triggerTextDownload(suggestedFileName, content) }.getOrDefault(false)) {
        suggestedFileName
    } else {
        null
    }
