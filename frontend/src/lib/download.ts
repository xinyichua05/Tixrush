/** Hands a file to the browser's "save" (a temporary link to the bytes, clicked once, then freed). */
export function saveFile(file: Blob, filename: string) {
  const url = URL.createObjectURL(file)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.appendChild(link)
  link.click()
  link.remove()
  // Give the browser a moment to start the download before the bytes are released.
  window.setTimeout(() => URL.revokeObjectURL(url), 10_000)
}
