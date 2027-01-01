module
prelude
public import Trusted.MirSemantics

@[expose] public section

namespace Spec

open Trusted.MirAst Trusted.MirSemantics

def readNonnullU64Identity : String := "rust-path-v1::read_nonnull_u64"
def writeNonnullU64Identity : String := "rust-path-v1::write_nonnull_u64"

def readNonnullU64Safety (q : Query) : Prop :=
  match q.args with
  | [.ptr pv] =>
    match pv.allocId with
    | none => False
    | some aid =>
      ∃ a : Allocation,
        findAllocation aid q.callerMem.allocations = some a ∧
        a.live = true ∧
        isInBounds a pv.offsetBytes.toNat 8 = true ∧
        isAligned a pv.offsetBytes.toNat 3 = true ∧
        isSliceAllInit ((a.bytes.drop pv.offsetBytes.toNat).take 8) = true
  | _ => False

def writeNonnullU64Safety (q : Query) : Prop :=
  match q.args with
  | [.ptr pv, .scalar _] =>
    match pv.allocId with
    | none => False
    | some aid =>
      ∃ a : Allocation,
        findAllocation aid q.callerMem.allocations = some a ∧
        a.live = true ∧
        a.mutability = .mut ∧
        isInBounds a pv.offsetBytes.toNat 8 = true ∧
        isAligned a pv.offsetBytes.toNat 3 = true
  | _ => False

def safetyPre (identity : String) (q : Query) : Prop :=
  if identity = readNonnullU64Identity then readNonnullU64Safety q
  else if identity = writeNonnullU64Identity then writeNonnullU64Safety q
  else False

def ffiGuardsPost (p : Program) : Prop :=
  (match Trusted.MirSemantics.getElem? p.bodies 0 with
   | none => False
   | some body =>
     body.identity = readNonnullU64Identity ∧
     ∀ (q : Query),
       ValidEntryArgsV2 body q →
       readNonnullU64Safety q →
       match q.args with
       | [.ptr pv] =>
         match pv.allocId with
         | none => False
         | some aid =>
           ∃ v : Val,
             loadIndirectV2 (entryMemoryWithCaller q.callerMem) (.int .i64 false)
               ⟨aid, pv.offsetBytes.toNat⟩ = .ok (some v) ∧
             BehaviorV2 (entryProgForBody p 0) q
               (TerminalOut.returned ⟨v, q.callerMem⟩)
       | _ => False) ∧
  (match Trusted.MirSemantics.getElem? p.bodies 1 with
   | none => False
   | some body =>
     body.identity = writeNonnullU64Identity ∧
     ∀ (q : Query),
       ValidEntryArgsV2 body q →
       writeNonnullU64Safety q →
       match q.args with
       | [.ptr pv, .scalar sv] =>
         match pv.allocId with
         | none => False
         | some aid =>
           ∃ m' : MemoryState,
             storeIndirectV2 (entryMemoryWithCaller q.callerMem) (.int .i64 false)
               ⟨aid, pv.offsetBytes.toNat⟩ (.scalar sv) = .ok m' ∧
             BehaviorV2 (entryProgForBody p 1) q
               (TerminalOut.returned ⟨.unit, extractCallerMemory q.callerMem m'⟩)
       | _ => False)

def specs : SpecsV2 := ⟨safetyPre, ffiGuardsPost⟩

end Spec

end
