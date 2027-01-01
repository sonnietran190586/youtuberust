//! Fixed-capacity generational handle slab (`HandleSlab`) built on `ferrodl_kernel::handle_math`.
//!
//! Prevents stale handle reuse and double-free across Android Activity and
//! SurfaceView destruction lifecycles.

use ferrodl_kernel::handle_math::{
    is_slot_handle_match, next_generation, pack_handle, unpack_index,
};

pub const MAX_HANDLES: usize = 64;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct SlotMeta {
    pub generation: u32,
    pub occupied: bool,
}

impl SlotMeta {
    pub const EMPTY: Self = Self {
        generation: 1,
        occupied: false,
    };
}

/// Validates a generational handle against slot metadata slice without panicking.
pub fn is_handle_valid(slots: &[SlotMeta], handle: u64) -> bool {
    if handle == 0 {
        return false;
    }
    let idx = unpack_index(handle) as usize;
    if idx >= slots.len() {
        return false;
    }
    let slot = slots[idx];
    is_slot_handle_match(handle, slot.occupied, slot.generation, idx as u32)
}

/// Allocates the first free slot in `slots`, returning a fresh non-zero handle.
pub fn alloc_slot(slots: &mut [SlotMeta]) -> Option<u64> {
    let mut i = 0;
    while i < slots.len() {
        if !slots[i].occupied {
            if slots[i].generation == 0 {
                slots[i].generation = 1;
            }
            slots[i].occupied = true;
            return Some(pack_handle(i as u32, slots[i].generation));
        }
        i += 1;
    }
    None
}

/// Releases a live slot iff `handle` matches its active generation, then bumps
/// the slot's generation (skipping `0`) so old handles can never alias new allocations.
pub fn release_slot(slots: &mut [SlotMeta], handle: u64) -> bool {
    if !is_handle_valid(slots, handle) {
        return false;
    }
    let idx = unpack_index(handle) as usize;
    slots[idx].occupied = false;
    slots[idx].generation = next_generation(slots[idx].generation);
    true
}

pub struct HandleSlab<T> {
    meta: [SlotMeta; MAX_HANDLES],
    values: [Option<T>; MAX_HANDLES],
}

impl<T> HandleSlab<T> {
    pub const fn new() -> Self {
        Self {
            meta: [SlotMeta::EMPTY; MAX_HANDLES],
            values: [const { None }; MAX_HANDLES],
        }
    }

    pub fn insert(&mut self, value: T) -> Option<u64> {
        let handle = alloc_slot(&mut self.meta)?;
        let idx = unpack_index(handle) as usize;
        self.values[idx] = Some(value);
        Some(handle)
    }

    pub fn get(&self, handle: u64) -> Option<&T> {
        if !is_handle_valid(&self.meta, handle) {
            return None;
        }
        let idx = unpack_index(handle) as usize;
        self.values[idx].as_ref()
    }

    pub fn get_mut(&mut self, handle: u64) -> Option<&mut T> {
        if !is_handle_valid(&self.meta, handle) {
            return None;
        }
        let idx = unpack_index(handle) as usize;
        self.values[idx].as_mut()
    }

    pub fn remove(&mut self, handle: u64) -> Option<T> {
        if !release_slot(&mut self.meta, handle) {
            return None;
        }
        let idx = unpack_index(handle) as usize;
        self.values[idx].take()
    }
}

impl<T> Default for HandleSlab<T> {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn generational_handle_rejects_double_free_and_stale_reuse() {
        let mut slab: HandleSlab<&'static str> = HandleSlab::new();
        let h1 = slab.insert("session_1").expect("slot available");
        assert_eq!(slab.get(h1), Some(&"session_1"));
        assert_eq!(slab.remove(h1), Some("session_1"));

        // Double remove fails cleanly
        assert_eq!(slab.remove(h1), None);
        assert_eq!(slab.get(h1), None);

        // Re-allocating reuses slot 0 with bumped generation, so h1 stays invalid
        let h2 = slab.insert("session_2").expect("slot available");
        assert_ne!(h1, h2);
        assert_eq!(unpack_index(h1), unpack_index(h2));
        assert_eq!(slab.get(h1), None);
        assert_eq!(slab.get(h2), Some(&"session_2"));
    }

    #[test]
    fn zero_and_out_of_bounds_handles_are_rejected() {
        let mut slab: HandleSlab<u32> = HandleSlab::new();
        assert_eq!(slab.get(0), None);
        assert_eq!(slab.get(pack_handle(999, 1)), None);
        assert_eq!(slab.remove(0), None);
    }
}
