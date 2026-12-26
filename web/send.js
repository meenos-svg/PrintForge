// Sends a file to a Tina2C over the home Wi-Fi. The printer runs a small web server on port 80 that copies
// uploads onto its card. This never starts a print: the person does that at the printer, with the bed in view.
const PRIVATE = /^(10\.\d{1,3}|192\.168|172\.(1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}$/;

/** Only addresses inside a home network, so a typo can't send a file out to the internet. */
export function cleanAddress(text) {
  const ip = text.trim().replace(/^https?:\/\//i, '').replace(/\/.*$/, '').replace(/:80$/, '');
  return PRIVATE.test(ip) && ip.split('.').every((n) => +n <= 255) ? ip : null;
}

/** Chrome 142 and up let a web page reach a device at home, once the person allows it. Others block it. */
export const canSend = () => typeof Request !== 'undefined' && 'targetAddressSpace' in Request.prototype;

const call = (ip, path, options, seconds) =>
  fetch(`http://${ip}/${path}`, { ...options, targetAddressSpace: 'local', cache: 'no-store', credentials: 'omit', signal: AbortSignal.timeout(seconds * 1000) });

/** Resolves to true when the printer itself confirmed the file, false when something answered but we can't read what. */
export async function sendToPrinter(address, file, text) {
  if (!address.trim()) throw new Error("Type the printer's IP number in the box first. On the printer, look under WIFI Network, then WIFI Info.");
  const ip = cleanAddress(address);
  if (!ip) throw new Error("That doesn't look like the printer's number. It has four parts with dots, like 192.168.1.50.");
  // Chrome asks its permission question here, so leave time to answer it. The printer may not let a page read
  // its replies. "no-cors" still tells us that something answered.
  try { await call(ip, 'api/version', { mode: 'no-cors' }, 60); } catch {
    throw new Error("Can't reach the printer. Check the number, that both are on the same Wi-Fi, and that you pressed Allow if Chrome asked.");
  }
  let state = '';
  try { state = (await (await call(ip, 'api/job', {}, 8)).json()).state ?? ''; } catch { /* not readable on every printer */ }
  if (/print|paus|cancel/i.test(state)) throw new Error('The printer is busy. Wait for it to finish, then send again.');

  const form = new FormData();
  form.append('filename', file);
  form.append('file', new Blob([text], { type: 'application/octet-stream' }), file);
  form.append('path', '');
  form.append('select', 'false');
  form.append('print', 'false');
  const readable = state !== '';
  let r;
  try { r = await call(ip, 'api/files/local', { method: 'POST', body: form, mode: readable ? 'cors' : 'no-cors' }, 900); } catch {
    throw new Error("It stopped partway. Don't print that file. Move closer to the Wi-Fi and send it again, or use the card.");
  }
  if (r.type !== 'opaque' && !r.ok) throw new Error('The printer turned the file down. Use the card for this one.');
  return r.type !== 'opaque';
}
