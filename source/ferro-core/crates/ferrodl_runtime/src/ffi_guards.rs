//! Narrow, Anneal-audited pointer and boundary validation guards for JNI / C-FFI.

/// Reads a `u64` from a non-null, properly aligned, live, initialized pointer.
///
/// # Safety
/// - `ptr` must be non-null, aligned to `align_of::<u64>()` (8 bytes), and point
///   to a live, initialized `u64` allocation for the duration of this call.
/// - No concurrent writes to `*ptr` may occur during the read.
pub unsafe fn read_nonnull_u64(ptr: *const u64) -> u64 {
    // SAFETY: Caller guarantees non-null, alignment, live initialized allocation, and no data race.
    unsafe { *ptr }
}

/// Writes a `u64` to a non-null, properly aligned, live, uniquely-owned pointer.
///
/// # Safety
/// - `ptr` must be non-null, aligned to `align_of::<u64>()` (8 bytes), and point
///   to a live, uniquely accessible allocation of at least 8 bytes.
/// - No concurrent reads or writes to `*ptr` may occur during the write.
pub unsafe fn write_nonnull_u64(ptr: *mut u64, value: u64) {
    // SAFETY: Caller guarantees non-null, alignment, live allocation, and exclusive write access.
    unsafe { *ptr = value; }
}

/// Checks that a byte length received over FFI is non-empty and within `max_len`.
pub fn validate_nonempty_ffi_len(len: usize, max_len: usize) -> bool {
    len > 0 && len <= max_len
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ffi_u64_read_write_roundtrip() {
        let mut slot: u64 = 42;
        // SAFETY: `slot` is a live, aligned stack variable with exclusive access in this test.
        let read = unsafe { read_nonnull_u64(&slot as *const u64) };
        assert_eq!(read, 42);
        // SAFETY: `slot` is uniquely owned by this test.
        unsafe { write_nonnull_u64(&mut slot as *mut u64, 99) };
        assert_eq!(slot, 99);
    }

    #[test]
    fn validate_nonempty_ffi_len_bounds() {
        assert!(!validate_nonempty_ffi_len(0, 1024));
        assert!(validate_nonempty_ffi_len(1, 1024));
        assert!(validate_nonempty_ffi_len(1024, 1024));
        assert!(!validate_nonempty_ffi_len(1025, 1024));
    }
}
