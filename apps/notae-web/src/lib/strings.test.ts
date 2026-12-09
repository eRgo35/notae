import { expect, test } from 'vitest';
import { parseStringsXml, renderModule } from '../../scripts/strings-core.mjs';

const parse = (body: string) => parseStringsXml(`<resources>${body}</resources>`);
const en = parse(`<string name="a">A</string>`);
const empty = parse('');

test('parses strings, plurals and escapes', () => {
  const p = parseStringsXml(
    `<resources><string name="a">It\\'s “%1$s”</string><plurals name="n"><item quantity="one">%d score</item><item quantity="other">%d scores</item></plurals></resources>`,
  );
  expect(p.strings.a).toBe("It's “%1$s”");
  expect(p.plurals.n?.other).toBe('%d scores');
});

test('unescapes Android escapes and XML references', () => {
  const p = parse(
    `<string name="a">\\"q\\" \\@ \\? a\\nb &amp; &lt; &#233; &#x20AC; 1\\u00a0%%</string>` +
      `<string name="b" translatable="false">Notae</string><!-- <string name="c">x</string> -->`,
  );
  expect(p.strings.a).toBe('"q" @ ? a\nb & < é € 1 %%');
  expect(p.strings.b).toBe('Notae');
  expect(p.strings.c).toBeUndefined();
});

test('refuses a Polish name missing in English', () => {
  expect(() => renderModule(en, parse(`<string name="extra">X</string>`))).toThrow(
    /not in English/,
  );
});

test('refuses a name in both the Android and the web files', () => {
  expect(() => renderModule([en, en], empty)).toThrow(/duplicate/);
});

test('refuses an unknown format', () => {
  expect(() => renderModule(parse(`<string name="a">%.1f</string>`), empty)).toThrow(/format/);
  expect(() => renderModule(en, parse(`<string name="a">50%</string>`))).toThrow(/format/);
});

test('the Android and web files generate without errors', async () => {
  const strings = await import('./strings.gen');
  expect(strings.en.zip_choose).toBe('Choose ZIP file');
  expect(strings.pl.zip_choose).toBeDefined();
  expect(strings.en.web_library).toBe('Library');
  expect(strings.pl.web_library).toBe('Biblioteka');
});
