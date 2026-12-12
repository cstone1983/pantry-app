# n8n workflow "Pantry: identify item with Claude"

Copies of the two Code nodes of the n8n workflow the server's `PANTRY_CLAUDE_HOOK_URL` points at
(webhook `/webhook/pantry-identify`). They are kept here so changes to them are reviewed with the
server code; the copy in n8n is what runs. The webhook's key check lives only in n8n.

Modes the server sends:

- `barcode`: Claude searches the web for the barcode (ask-claude `web` mode).
- `photo`: Claude reads a photo of a package front; the barcode goes along as a hint.
- `item`: a photo of something with no barcode (produce, bulk, bakery, leftovers). Also answers
  `loose`, `count` and `unit`.
