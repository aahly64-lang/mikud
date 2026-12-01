# Mikud family server (Google Apps Script)

Runs in the parent's own Google account. Sends release requests (Approve / Deny buttons), recovery
codes and a test email from that account. Stores only pairing data – no usage, browsing or messages.

Deploy once:
1. https://script.google.com/home/projects/create
2. Replace the editor's content with `Code.gs`, save.
3. Deploy → New deployment → type "Web app" → Execute as **Me**, Who has access **Anyone** → Deploy.
4. Authorize (Advanced → Go to … → Allow).
5. Put the Web app URL in `backend/url.txt` (the app build reads it).

`node backend/test.js` runs the whole flow against fakes of the Apps Script services.
After changing `Code.gs`: Deploy → Manage deployments → edit → Version: New version (the URL stays the same).
