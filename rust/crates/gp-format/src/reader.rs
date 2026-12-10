use crate::{Error, Result};

/// Little-endian cursor. Never allocates more than the bytes left in the file.
pub(crate) struct Reader<'a> {
    data: &'a [u8],
    offset: usize,
}

impl<'a> Reader<'a> {
    pub fn new(data: &'a [u8]) -> Self {
        Self { data, offset: 0 }
    }

    pub fn remaining(&self) -> usize {
        self.data.len().saturating_sub(self.offset)
    }

    pub fn bytes(&mut self, count: usize) -> Result<&'a [u8]> {
        let eof = Error::UnexpectedEof { offset: self.offset, needed: count };
        let Some(end) = self.offset.checked_add(count) else { return Err(eof) };
        let Some(slice) = self.data.get(self.offset..end) else { return Err(eof) };
        self.offset = end;
        Ok(slice)
    }

    fn array<const N: usize>(&mut self) -> Result<[u8; N]> {
        let eof = Error::UnexpectedEof { offset: self.offset, needed: N };
        self.bytes(N)?.try_into().map_err(|_| eof)
    }

    pub fn skip(&mut self, count: usize) -> Result<()> {
        self.bytes(count).map(drop)
    }

    pub fn u8(&mut self) -> Result<u8> {
        Ok(u8::from_le_bytes(self.array()?))
    }

    /// Signed byte, widened: the model stores every number as `i32`.
    pub fn i8(&mut self) -> Result<i32> {
        Ok(i8::from_le_bytes(self.array()?).into())
    }

    pub fn bool(&mut self) -> Result<bool> {
        Ok(self.u8()? != 0)
    }

    pub fn u16(&mut self) -> Result<u16> {
        Ok(u16::from_le_bytes(self.array()?))
    }

    pub fn i32(&mut self) -> Result<i32> {
        Ok(i32::from_le_bytes(self.array()?))
    }

    /// Element count. Callers must not preallocate it: a corrupt file can claim any number.
    pub fn count(&mut self) -> Result<usize> {
        usize::try_from(self.i32()?).map_err(|_| Error::Corrupt("negative count"))
    }

    /// One length byte followed by a field of exactly `size` bytes.
    pub fn byte_size_string(&mut self, size: usize) -> Result<String> {
        let len = usize::from(self.u8()?);
        Ok(decode(self.bytes(size)?, len))
    }

    /// `int(size + 1)`, length byte, `size` bytes. A non-positive int is an empty string with nothing after it.
    pub fn int_byte_size_string(&mut self) -> Result<String> {
        let Ok(total @ 1..) = usize::try_from(self.i32()?) else { return Ok(String::new()) };
        let len = usize::from(self.u8()?);
        Ok(decode(self.bytes(total - 1)?, len))
    }

    /// `int(size)`, `size` bytes.
    pub fn int_size_string(&mut self) -> Result<String> {
        let len = usize::try_from(self.i32()?).unwrap_or(0);
        Ok(decode(self.bytes(len)?, len))
    }

    pub fn color_rgb(&mut self) -> Result<i32> {
        let [r, g, b, _] = self.array()?;
        Ok(i32::from_be_bytes([0, r, g, b]))
    }
}

fn decode(bytes: &[u8], len: usize) -> String {
    bytes.iter().take(len).map(|b| craft_codepage::cp1252(*b)).collect()
}
