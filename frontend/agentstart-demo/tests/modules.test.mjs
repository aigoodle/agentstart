import { globSync } from 'node:fs'
import { pathToFileURL } from 'node:url'

// Tests travel with their modules. Empty and partial starters use the same command.
for (const file of globSync('src/modules/**/*.test.mjs').sort()) {
  await import(pathToFileURL(file))
}
