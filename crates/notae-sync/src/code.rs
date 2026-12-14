//! The sync code: a 32-byte random seed shown as 24 words of the BIP-39 English list.

use sha2::{Digest, Sha256};

use crate::{Error, wordlist};

/// The seed of a sync chain. Whoever holds it can read and write the chain.
#[derive(Clone, PartialEq, Eq)]
pub struct SyncCode {
    seed: [u8; 32],
}

impl SyncCode {
    /// A new chain's code from 32 random bytes of the OS (or the browser).
    pub fn generate() -> Result<Self, Error> {
        let mut seed = [0u8; 32];
        getrandom::fill(&mut seed).map_err(|e| Error::Random(e.to_string()))?;
        Ok(Self { seed })
    }

    /// The code of a known seed.
    pub fn from_seed(seed: [u8; 32]) -> Self {
        Self { seed }
    }

    /// The seed, the input of [`crate::ChainKeys::derive`].
    pub fn seed(&self) -> &[u8; 32] {
        &self.seed
    }

    /// The 24 words, lowercase, separated by single spaces.
    pub fn words(&self) -> String {
        let bits = self.bits();
        let words: Vec<&str> = (0..24)
            .map(|i| wordlist::ENGLISH[index_at(&bits, i)])
            .collect();
        words.join(" ")
    }

    /// Reads 24 words as typed or pasted: any case, any whitespace between them. A wrong word
    /// count, an unknown word or a wrong checksum is refused, so a typo never reaches the server.
    pub fn parse(text: &str) -> Result<Self, Error> {
        let words: Vec<String> = text.split_whitespace().map(str::to_lowercase).collect();
        if words.len() != 24 {
            return Err(Error::WordCount(words.len()));
        }
        // 24 × 11 bits = 264 bits: the 256-bit seed, then its 8-bit checksum.
        let mut bits = [0u8; 33];
        for (i, word) in words.iter().enumerate() {
            let index = wordlist::ENGLISH
                .binary_search(&word.as_str())
                .map_err(|_| Error::UnknownWord(word.clone()))?;
            for bit in 0..11 {
                if index >> (10 - bit) & 1 == 1 {
                    let at = i * 11 + bit;
                    bits[at / 8] |= 0x80 >> (at % 8);
                }
            }
        }
        let mut seed = [0u8; 32];
        seed.copy_from_slice(&bits[..32]);
        let code = Self { seed };
        if code.bits()[32] != bits[32] {
            return Err(Error::Checksum);
        }
        Ok(code)
    }

    /// The seed followed by the first byte of its SHA-256 (BIP-39's checksum for 256 bits).
    fn bits(&self) -> [u8; 33] {
        let mut bits = [0u8; 33];
        bits[..32].copy_from_slice(&self.seed);
        bits[32] = Sha256::digest(self.seed)[0];
        bits
    }
}

/// The `i`-th 11-bit group of `bits`, most significant bit first.
fn index_at(bits: &[u8; 33], i: usize) -> usize {
    (0..11).fold(0, |index, bit| {
        let at = i * 11 + bit;
        index << 1 | usize::from(bits[at / 8] >> (7 - at % 8) & 1)
    })
}

impl std::fmt::Debug for SyncCode {
    // The seed is the whole secret: never print it.
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("SyncCode(..)")
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::hex;

    fn seed(text: &str) -> [u8; 32] {
        hex::decode(text).unwrap().try_into().unwrap()
    }

    // The 256-bit vectors of BIP-39 (github.com/trezor/python-mnemonic, vectors.json).
    const VECTORS: [(&str, &str); 5] = [
        (
            "0000000000000000000000000000000000000000000000000000000000000000",
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon art",
        ),
        (
            "7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f",
            "legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth title",
        ),
        (
            "8080808080808080808080808080808080808080808080808080808080808080",
            "letter advice cage absurd amount doctor acoustic avoid letter advice cage absurd amount doctor acoustic avoid letter advice cage absurd amount doctor acoustic bless",
        ),
        (
            "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
            "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo vote",
        ),
        (
            "68a79eaca2324873eacc50cb9c6eca8cc68ea5d936f98787c60c7ebc74e6ce7c",
            "hamster diagram private dutch cause delay private meat slide toddler razor book happy fancy gospel tennis maple dilemma loan word shrug inflict delay length",
        ),
    ];

    #[test]
    fn bip39_vectors() {
        for (entropy, words) in VECTORS {
            let code = SyncCode::from_seed(seed(entropy));
            assert_eq!(code.words(), words);
            assert_eq!(SyncCode::parse(words).unwrap().seed(), &seed(entropy));
        }
    }

    #[test]
    fn generated_codes_round_trip_and_differ() {
        let a = SyncCode::generate().unwrap();
        let b = SyncCode::generate().unwrap();
        assert!(a != b);
        assert_eq!(a.words().split(' ').count(), 24);
        assert!(SyncCode::parse(&a.words()).unwrap() == a);
    }

    #[test]
    fn parse_tolerates_case_and_spacing() {
        let words = format!("  {}\n", VECTORS[1].1.to_uppercase().replace(' ', "   "));
        assert_eq!(SyncCode::parse(&words).unwrap().seed(), &seed(VECTORS[1].0));
    }

    #[test]
    fn parse_refuses_bad_codes() {
        assert_eq!(
            SyncCode::parse("abandon art").err(),
            Some(Error::WordCount(2))
        );
        let unknown = VECTORS[0].1.replace("art", "notaword");
        assert_eq!(
            SyncCode::parse(&unknown).err(),
            Some(Error::UnknownWord("notaword".into()))
        );
        // The last word carries the checksum: "abandon" × 24 has the wrong one.
        let bad = ["abandon"; 24].join(" ");
        assert_eq!(SyncCode::parse(&bad).err(), Some(Error::Checksum));
    }
}
