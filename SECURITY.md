# Security

PiggyBank keeps everything on the phone. The only things that leave it are the optional sync with a private Google Sheet
(an address and a secret that only the owner has) and public price quotes (a symbol or ISIN, never an amount).

If you find a way to read, change or leak someone's data, please do not open a public issue: write to the repository owner
through the contact in their GitHub profile. Include the steps to reproduce, with made-up data.

What is in scope: the app, `bridge/Code.gs` and the desktop tool. Signing keys, the secret of the bridge and the address of
the sheet are never in this repository; if you see one, report it the same way.
