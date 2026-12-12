// Code page 852 (DOS Latin 2), the Polish Windows tools' ZIP names; TextDecoder has no CP852.

/** The characters of bytes 0x80–0xFF, in order; below 0x80 CP852 is ASCII. */
const HIGH =
  'ÇüéâäůćçłëŐőîŹÄĆÉĹĺôöĽľŚśÖÜŤťŁ×č' +
  'áíóúĄąŽžĘę¬źČş«»░▒▓│┤ÁÂĚŞ╣║╗╝Żż┐' +
  '└┴┬├─┼Ăă╚╔╩╦╠═╬¤đĐĎËďŇÍÎě┘┌█▄ŢŮ▀' +
  'ÓßÔŃńňŠšŔÚŕŰýÝţ´­˝˛ˇ˘§÷¸°¨˙űŘř■ ';

/** [bytes] read as CP852; every byte maps to a character. */
export function decodeCp852(bytes: Uint8Array): string {
  let out = '';
  for (const b of bytes) out += b < 0x80 ? String.fromCharCode(b) : HIGH.charAt(b - 0x80);
  return out;
}
