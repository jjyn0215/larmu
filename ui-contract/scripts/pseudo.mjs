// en-XA, the pseudo-locale (docs/i18n-plan.md 2.7): every letter accented, 40 % longer (vowels doubled, then short `ẋ` words
// so lines can still break), in [ ]; `{name}` placeholders untouched. Development only: the web's dev server (gen-strings
// --drafts) and the app's drafts builds (gradle/ui-contract.gradle.kts Pseudo, the same rule and the same test cases).
export const PSEUDO = 'en-XA';
const FROM = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ';
const TO = [...'áƀçđéƒĝĥíĵķĺɱñóþǫŕšţúṽŵẋýžÁƁÇĐÉƑĜĤÍĴĶĹṀÑÓÞǪŔŠŢÚṼŴẊÝŽ'];
const PLACEHOLDER = /\{\w+\}/g;

export function pseudo(text) {
  let budget = Math.ceil(text.replace(PLACEHOLDER, '').length * 0.4);
  let out = '[';
  const plain = (part) => {
    for (const c of part) {
      const i = FROM.indexOf(c);
      const m = i >= 0 ? TO[i] : c;
      out += m;
      if (budget > 0 && 'aeiouAEIOU'.includes(c)) { out += m; budget--; }
    }
  };
  let last = 0;
  for (const match of text.matchAll(PLACEHOLDER)) { plain(text.slice(last, match.index)); out += match[0]; last = match.index + match[0].length; }
  plain(text.slice(last));
  while (budget > 0) { const n = Math.min(budget, 5); out += ' ' + 'ẋ'.repeat(n); budget -= n; }
  return out + ']';
}
