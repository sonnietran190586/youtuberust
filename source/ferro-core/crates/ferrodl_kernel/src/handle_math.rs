//! Pure scalar generational handle math (`#![no_std]`, MIR Profile v1).
//!
//! Generation `0` is reserved as invalid so handle `0` can never refer to a live slot.

/// Packs `(index, generation)` into an opaque non-zero `u64` handle.
pub const fn pack_handle(index: u32, generation: u32) -> u64 {
    ((generation as u64) << 32) | (index as u64)
}

pub const fn unpack_index(handle: u64) -> u32 {
    (handle & 0xFFFF_FFFF) as u32
}

pub const fn unpack_generation(handle: u64) -> u32 {
    (handle >> 32) as u32
}

/// Advances generation by 1 while skipping `0` so stale handles never alias.
pub fn next_generation(current_gen: u32) -> u32 {
    if current_gen == u32::MAX {
        1
    } else if current_gen == 0 {
        1
    } else {
        ((current_gen as u64) + 1) as u32
    }
}

/// Pure scalar slot-validation check (no slice references).
pub fn is_slot_handle_match(
    handle: u64,
    slot_occupied: bool,
    slot_generation: u32,
    expected_index: u32,
) -> bool {
    if handle == 0 {
        false
    } else {
        let idx = (handle & 0xFFFF_FFFF) as u32;
        let gen = (handle >> 32) as u32;
        if gen == 0 {
            false
        } else if !slot_occupied {
            false
        } else if idx != expected_index {
            false
        } else {
            slot_generation == gen
        }
    }
}
