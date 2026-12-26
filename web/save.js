/** Saves the file. Chromebooks and laptops can pick the card directly; phones get a normal download. */
export async function saveGcode(file, text) {
  if (window.showSaveFilePicker) {
    try {
      const h = await showSaveFilePicker({ suggestedName: file, types: [{ description: 'Print file', accept: { 'application/octet-stream': ['.gcode'] } }] });
      const w = await h.createWritable();
      await w.write(text);
      await w.close();
      return `Saved ${h.name}. Eject the card before you pull it out.`;
    } catch (e) {
      if (e.name === 'AbortError') return null; // they closed the window
    }
  }
  const url = URL.createObjectURL(new Blob([text], { type: 'application/octet-stream' }));
  const a = Object.assign(document.createElement('a'), { href: url, download: file });
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60000);
  return `${file} is in your Downloads. Copy it to the card.`;
}
