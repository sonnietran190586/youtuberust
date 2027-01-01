module
prelude
import Init.Data.BitVec.Lemmas
import Init.Data.Nat.Lemmas
import Init.Data.List.Lemmas
import Spec
public import Expected
import Anneal.MirWp.V2ReturnMem
import Anneal.MirWp.V2StepShield

namespace Proof

open Trusted.MirAst Trusted.MirSemantics Anneal.MirWp

private theorem ite_bool_false {α : Type u} {b : Bool} {t f : α}
    (h : b = false) : (if b = true then t else f) = f := by
  rw [h]
  rfl

private theorem nat_max_zero (n : Nat) : Nat.max n 0 = n := by
  change (if n ≤ 0 then 0 else n) = n
  cases n with
  | zero => rfl
  | succ k =>
    have hGt : ¬ (k + 1 ≤ 0) := fun h => nomatch h
    change (if k + 1 ≤ 0 then 0 else k + 1) = k + 1
    exact ite_eq_right hGt

private theorem isSliceAllInit_take_eight (bs : List AllocByte)
    (hLen : bs.length = 8) (hInit : isSliceAllInit bs = true) :
    ∃ b0 b1 b2 b3 b4 b5 b6 b7 p0 p1 p2 p3 p4 p5 p6 p7,
      bs = [
        .init b0 p0, .init b1 p1, .init b2 p2, .init b3 p3,
        .init b4 p4, .init b5 p5, .init b6 p6, .init b7 p7
      ] := by
  cases bs with
  | nil => cases hLen
  | cons x0 r0 =>
    cases x0 with
    | uninit => exact Bool.noConfusion hInit
    | init b0 p0 =>
      cases r0 with
      | nil => cases hLen
      | cons x1 r1 =>
        cases x1 with
        | uninit => exact Bool.noConfusion hInit
        | init b1 p1 =>
          cases r1 with
          | nil => cases hLen
          | cons x2 r2 =>
            cases x2 with
            | uninit => exact Bool.noConfusion hInit
            | init b2 p2 =>
              cases r2 with
              | nil => cases hLen
              | cons x3 r3 =>
                cases x3 with
                | uninit => exact Bool.noConfusion hInit
                | init b3 p3 =>
                  cases r3 with
                  | nil => cases hLen
                  | cons x4 r4 =>
                    cases x4 with
                    | uninit => exact Bool.noConfusion hInit
                    | init b4 p4 =>
                      cases r4 with
                      | nil => cases hLen
                      | cons x5 r5 =>
                        cases x5 with
                        | uninit => exact Bool.noConfusion hInit
                        | init b5 p5 =>
                          cases r5 with
                          | nil => cases hLen
                          | cons x6 r6 =>
                            cases x6 with
                            | uninit => exact Bool.noConfusion hInit
                            | init b6 p6 =>
                              cases r6 with
                              | nil => cases hLen
                              | cons x7 r7 =>
                                cases x7 with
                                | uninit => exact Bool.noConfusion hInit
                                | init b7 p7 =>
                                  cases r7 with
                                  | nil =>
                                    exact ⟨b0, b1, b2, b3, b4, b5, b6, b7,
                                      p0, p1, p2, p3, p4, p5, p6, p7, rfl⟩
                                  | cons _ _ => cases hLen

private theorem decodeUInt_little_eight_lt
    (b0 b1 b2 b3 b4 b5 b6 b7 : UInt8) :
    decodeUInt TargetEndian.little [b0, b1, b2, b3, b4, b5, b6, b7] <
      Nat.pow 2 64 := by
  unfold decodeUInt
  have hLt := natOfLeBytes_lt [b0, b1, b2, b3, b4, b5, b6, b7]
  have hEq :
      Nat.pow 256 [b0, b1, b2, b3, b4, b5, b6, b7].length = Nat.pow 2 64 := by
    change Nat.pow 256 8 = Nat.pow 2 64
    decide
  rw [hEq] at hLt
  exact hLt

private theorem encodeUInt_little_eight_len (v : Nat) :
    (encodeUInt TargetEndian.little 8 v).length = 8 := by
  rfl

private theorem ite_bool_true {α : Type u} {b : Bool} {t f : α}
    (h : b = true) : (if b = true then t else f) = t := by
  rw [h]
  rfl

private theorem decode_check_i64_of_lt (n : Nat) (hLt : n < Nat.pow 2 64) :
    evalConstLit (.int .i64 false) (.scalar (BitVec.ofNat 128 n)) =
      .ok (.scalar ⟨.i64, false, BitVec.ofNat 128 n⟩) ∧
    checkValV2 (.scalar ⟨.i64, false, BitVec.ofNat 128 n⟩) (.int .i64 false) = true := by
  have hTrunc := truncateBits_ofNat_of_lt .i64 hLt
  unfold evalConstLit
  dsimp only
  have hBne :
      (truncateBits .i64 (BitVec.ofNat 128 n) != BitVec.ofNat 128 n) = false := by
    rw [hTrunc]
    exact bne_self_eq_false _
  rw [ite_bool_false hBne]
  rw [hTrunc]
  refine ⟨rfl, ?_⟩
  unfold checkValV2 checkVal Val.ty? ScalarVal.wf
  dsimp only
  have hEqBv :
      (truncateBits .i64 (BitVec.ofNat 128 n) == BitVec.ofNat 128 n) = true := by
    rw [hTrunc]
    exact beq_self_eq_true _
  rw [ite_bool_true hEqBv]
  rfl

private theorem decodeValV2_i64_init8_ok (b0 b1 b2 b3 b4 b5 b6 b7 : UInt8)
    (p0 p1 p2 p3 p4 p5 p6 p7 : Option AllocId) :
    ∃ sv : ScalarVal,
      decodeValV2 profileV2TargetEndian (.int .i64 false)
        [.init b0 p0, .init b1 p1, .init b2 p2, .init b3 p3,
         .init b4 p4, .init b5 p5, .init b6 p6, .init b7 p7] =
        .ok (some (.scalar sv)) ∧
      checkValV2 (.scalar sv) (.int .i64 false) = true := by
  have hUnf :
      decodeValV2 profileV2TargetEndian (.int .i64 false)
        [.init b0 p0, .init b1 p1, .init b2 p2, .init b3 p3,
         .init b4 p4, .init b5 p5, .init b6 p6, .init b7 p7] =
      match evalConstLit (.int .i64 false)
          (.scalar (BitVec.ofNat 128
            (decodeUInt TargetEndian.little [b0, b1, b2, b3, b4, b5, b6, b7]))) with
      | .ok v => .ok (some v)
      | .error k => .error k := by
    unfold decodeValV2 decodeVal
    rw [show layoutOfTy (.int .i64 false) = some ⟨8, 3⟩ from rfl]
    dsimp only
    rw [show ([AllocByte.init b0 p0, .init b1 p1, .init b2 p2, .init b3 p3,
               .init b4 p4, .init b5 p5, .init b6 p6, .init b7 p7].length) = 8 from rfl]
    rw [show (!Nat.beq 8 8) = false from rfl, ite_bool_false rfl,
        show Nat.beq 8 0 = false from rfl, ite_bool_false rfl]
    rw [show initBytes? [AllocByte.init b0 p0, .init b1 p1, .init b2 p2, .init b3 p3,
               .init b4 p4, .init b5 p5, .init b6 p6, .init b7 p7] =
        some [b0, b1, b2, b3, b4, b5, b6, b7] from rfl]
    rfl
  rw [hUnf]
  have hLt := decodeUInt_little_eight_lt b0 b1 b2 b3 b4 b5 b6 b7
  have hCore := decode_check_i64_of_lt
    (decodeUInt TargetEndian.little [b0, b1, b2, b3, b4, b5, b6, b7]) hLt
  rw [hCore.1]
  exact ⟨_, rfl, hCore.2⟩

private theorem readNonnullU64_ok (cm : CallerMemory) (pv : PtrVal) (aid : AllocId)
    (a : Allocation)
    (hFind : findAllocation aid cm.allocations = some a)
    (hLive : a.live = true)
    (hBounds : isInBounds a pv.offsetBytes.toNat 8 = true)
    (hAlign : isAligned a pv.offsetBytes.toNat 3 = true)
    (hInit : isSliceAllInit ((a.bytes.drop pv.offsetBytes.toNat).take 8) = true) :
    ∃ sv : ScalarVal,
      loadIndirectV2 (entryMemoryWithCaller cm) (.int .i64 false)
        ⟨aid, pv.offsetBytes.toNat⟩ = .ok (some (.scalar sv)) ∧
      checkValV2 (.scalar sv) (.int .i64 false) = true := by
  unfold loadIndirectV2
  rw [show layoutOfTyV2 (.int .i64 false) = some ⟨8, 3⟩ from rfl]
  dsimp only
  have hRead : readBytes (entryMemoryWithCaller cm) ⟨aid, pv.offsetBytes.toNat⟩ 8 3 =
      .ok ((a.bytes.drop pv.offsetBytes.toNat).take 8) :=
    readBytes_ok_of_alloc (m := entryMemoryWithCaller cm) hFind hLive hBounds hAlign
  rw [hRead]
  have hLe : pv.offsetBytes.toNat + 8 ≤ a.bytes.length := by
    unfold isInBounds at hBounds
    exact Nat.le_of_ble_eq_true hBounds
  have hTakeLen : ((a.bytes.drop pv.offsetBytes.toNat).take 8).length = 8 :=
    list_drop_take_len pv.offsetBytes.toNat 8 a.bytes hLe
  match isSliceAllInit_take_eight _ hTakeLen hInit with
  | ⟨b0, b1, b2, b3, b4, b5, b6, b7, p0, p1, p2, p3, p4, p5, p6, p7, hEq⟩ =>
    rw [hEq]
    exact decodeValV2_i64_init8_ok b0 b1 b2 b3 b4 b5 b6 b7 p0 p1 p2 p3 p4 p5 p6 p7

private theorem readNonnullU64_correct (q : Query)
    (hValid : ValidEntryArgsV2 Captured.body_0 q)
    (hSafe : Spec.readNonnullU64Safety q) :
    WellFormedV2 (entryProgForBody Captured.program 0) q ∧
    match q.args with
    | [.ptr pv] =>
      match pv.allocId with
      | none => False
      | some aid =>
        ∃ v : Val,
          loadIndirectV2 (entryMemoryWithCaller q.callerMem) (.int .i64 false)
            ⟨aid, pv.offsetBytes.toNat⟩ = .ok (some v) ∧
          BehaviorV2 (entryProgForBody Captured.program 0) q
            (TerminalOut.returned ⟨v, q.callerMem⟩)
    | _ => False := by
  have hCallerValid := hValid.1
  have hArgsMatch := hValid.2.1
  have hRefs := hValid.2.2.1
  have hDisj := hValid.2.2.2.1
  cases q with
  | mk args cm =>
    dsimp only at hCallerValid hArgsMatch hRefs hDisj
    unfold Spec.readNonnullU64Safety at hSafe
    dsimp only at hSafe
    cases args with
    | nil => exact False.elim hSafe
    | cons a0 rest =>
      cases rest with
      | cons _ _ => cases a0 <;> (change False at hSafe; exact False.elim hSafe)
      | nil =>
        cases a0 with
        | scalar _ | slicePtr _ _ | vec _ _ _ | boxPtr _ _ | rangeTo _
        | rangeFrom _ | range _ _
        | optionVal _ | bool _ | char _ | ordering _ | unit | enumVal _ _
        | tuple _ | array _ | bytes _ | adtVal _ _ | dynPtr _ _ | dynMeta _ =>
          exact False.elim hSafe
        | ptr pv =>
          dsimp only at hSafe
          cases hAid : pv.allocId with
          | none => rw [hAid] at hSafe; exact False.elim hSafe
          | some aid =>
            rw [hAid] at hSafe
            dsimp only at hSafe
            match hSafe with
            | ⟨a, hFind, hLive, hBounds, hAlign, hInit⟩ =>
              match readNonnullU64_ok cm pv aid a hFind hLive hBounds hAlign hInit with
              | ⟨sv, hLoad, hVWf⟩ =>
                have hEntryEq0 :
                    entryMemoryForArgsV2 cm
                      ((Captured.body_0.locals.drop 1).take Captured.body_0.argumentCount)
                      [.ptr pv] = entryMemoryWithCaller cm := by
                  apply entryMemoryForArgsV2_eq_entryMemoryWithCaller
                  dsimp only [maxValPtrAllocIdList, maxValPtrAllocId]
                  rw [hAid]
                  dsimp only [Option.getD]
                  rw [nat_max_zero aid]
                  exact entryMemoryWithCaller_nextAllocId_ge_succ hFind
                have hStep0 :
                    initStateV2 (entryProgForBody Captured.program 0) ⟨[.ptr pv], cm⟩ =
                      .ok (stateV2
                        (frameV2 0 0 0 [.immediate none, .immediate (some (.ptr pv))])
                        cm (entryMemoryWithCaller cm)) := by
                  rw [← hEntryEq0]
                  exact initStateV2_ok_of (p := entryProgForBody Captured.program 0)
                    (q := ⟨[.ptr pv], cm⟩) (body := Captured.body_0)
                    rfl rfl hCallerValid rfl rfl rfl rfl rfl rfl rfl rfl
                    hArgsMatch hRefs hDisj
                have hReadP : readPlaceV2 Captured.body_0.locals
                    [.immediate none, .immediate (some (.ptr pv))]
                    (entryMemoryWithCaller cm) false ⟨1, [.deref]⟩ =
                    .ok (.int .i64 false, some (.scalar sv),
                      [.immediate none, .immediate (some (.ptr pv))],
                      entryMemoryWithCaller cm) := by
                  unfold readPlaceV2
                  change (match pv.allocId with
                    | none => _
                    | some aid =>
                      match loadIndirectV2 (entryMemoryWithCaller cm)
                          (MirTy.int IntWidth.i64 false) ⟨aid, pv.offsetBytes.toNat⟩ with
                      | Except.error k => Except.error k
                      | Except.ok optVal =>
                        Except.ok (MirTy.int IntWidth.i64 false, optVal,
                          [LocalSlot.immediate none, LocalSlot.immediate (some (Val.ptr pv))],
                          entryMemoryWithCaller cm)) = _
                  rw [hAid]
                  dsimp only
                  rw [hLoad]
                have hStep1 : evalStepV2 (entryProgForBody Captured.program 0)
                    (stateV2
                      (frameV2 0 0 0 [.immediate none, .immediate (some (.ptr pv))])
                      cm (entryMemoryWithCaller cm)) =
                    .step (stateV2
                      (frameV2 0 0 1
                        [.immediate (some (Val.scalar sv)), .immediate (some (.ptr pv))])
                      cm (entryMemoryWithCaller cm)) := by
                  refine evalStepV2_assign_local rfl rfl rfl rfl ?_
                    (writePlaceDestV2_immediate_ok
                      (locals := [.immediate none, .immediate (some (.ptr pv))]) hVWf rfl rfl)
                  unfold evalRvalueV2 evalOperandToSlotV2
                  dsimp only
                  rw [hReadP]
                  rfl
                have hStep2 : evalStepV2 (entryProgForBody Captured.program 0)
                    (stateV2
                      (frameV2 0 0 1
                        [.immediate (some (Val.scalar sv)), .immediate (some (.ptr pv))])
                      cm (entryMemoryWithCaller cm)) =
                    .done (.returned ⟨.scalar sv, cm⟩) := by
                  change StepResult.done
                    (TerminalOut.returned
                      ⟨.scalar sv,
                        extractReturnMemoryV2 cm (entryMemoryWithCaller cm) _⟩) = _
                  rw [extractReturnMemoryV2_entry_eq _ hCallerValid]
                have hRes := wellFormed_and_behaviorV2_of_runsV2 hStep0
                  (runsV2_step hStep1 (runsV2_done hStep2 rfl))
                refine ⟨hRes.1, ?_⟩
                dsimp only
                rw [hAid]
                exact ⟨.scalar sv, hLoad, hRes.2⟩

private theorem storeNonnullU64_ok (cm : CallerMemory) (pv : PtrVal) (aid : AllocId)
    (a : Allocation) (sv : ScalarVal)
    (hCheck : checkValV2 (.scalar sv) (.int .i64 false) = true)
    (hFind : findAllocation aid cm.allocations = some a)
    (hLive : a.live = true)
    (hMut : a.mutability = .mut)
    (hBounds : isInBounds a pv.offsetBytes.toNat 8 = true)
    (hAlign : isAligned a pv.offsetBytes.toNat 3 = true) :
    ∃ m' : MemoryState,
      storeIndirectV2 (entryMemoryWithCaller cm) (.int .i64 false)
        ⟨aid, pv.offsetBytes.toNat⟩ (.scalar sv) = .ok m' := by
  unfold storeIndirectV2
  rw [show layoutOfTyV2 (.int .i64 false) = some ⟨8, 3⟩ from rfl]
  dsimp only
  have hEnc :
      encodeValV2 profileV2TargetEndian (.int .i64 false) (.scalar sv) =
        .ok ((encodeUInt profileV2TargetEndian 8 sv.bits.toNat).map
          (fun b => AllocByte.init b none)) := by
    unfold encodeValV2
    rw [ite_bool_false (by rw [hCheck]; rfl)]
    dsimp only
    unfold encodeVal
    have hCheck1 : checkVal (.scalar sv) (.int .i64 false) = true := hCheck
    rw [ite_bool_false (by rw [hCheck1]; rfl)]
    rfl
  rw [hEnc]
  dsimp only
  have hLen :
      ((encodeUInt profileV2TargetEndian 8 sv.bits.toNat).map
        (fun b => AllocByte.init b none)).length = 8 := by
    rw [List.length_map]
    exact encodeUInt_little_eight_len sv.bits.toNat
  have hBounds' :
      isInBounds a pv.offsetBytes.toNat
        ((encodeUInt profileV2TargetEndian 8 sv.bits.toNat).map
          (fun b => AllocByte.init b none)).length = true := by
    rw [hLen]
    exact hBounds
  have hWrite :=
    writeBytes_ok_of_alloc (m := entryMemoryWithCaller cm)
      (place := ⟨aid, pv.offsetBytes.toNat⟩) (alignLog2 := 3)
      (bytes := (encodeUInt profileV2TargetEndian 8 sv.bits.toNat).map
        (fun b => AllocByte.init b none))
      hFind hLive hMut hBounds' hAlign
  rw [hWrite]
  rw [hLen]
  exact ⟨_, rfl⟩

private theorem writeNonnullU64_correct (q : Query)
    (hValid : ValidEntryArgsV2 Captured.body_1 q)
    (hSafe : Spec.writeNonnullU64Safety q) :
    WellFormedV2 (entryProgForBody Captured.program 1) q ∧
    match q.args with
    | [.ptr pv, .scalar sv] =>
      match pv.allocId with
      | none => False
      | some aid =>
        ∃ m' : MemoryState,
          storeIndirectV2 (entryMemoryWithCaller q.callerMem) (.int .i64 false)
            ⟨aid, pv.offsetBytes.toNat⟩ (.scalar sv) = .ok m' ∧
          BehaviorV2 (entryProgForBody Captured.program 1) q
            (TerminalOut.returned ⟨.unit, extractCallerMemory q.callerMem m'⟩)
    | _ => False := by
  have hCallerValid := hValid.1
  have hArgsMatch := hValid.2.1
  have hRefs := hValid.2.2.1
  have hDisj := hValid.2.2.2.1
  cases q with
  | mk args cm =>
    dsimp only at hCallerValid hArgsMatch hRefs hDisj
    unfold Spec.writeNonnullU64Safety at hSafe
    dsimp only at hSafe
    cases args with
    | nil => exact False.elim hSafe
    | cons a0 rest0 =>
      cases rest0 with
      | nil => cases a0 <;> (change False at hSafe; exact False.elim hSafe)
      | cons a1 rest1 =>
        cases rest1 with
        | cons _ _ =>
          cases a0 <;> cases a1 <;> (change False at hSafe; exact False.elim hSafe)
        | nil =>
          cases a0 with
          | scalar _ | slicePtr _ _ | vec _ _ _ | boxPtr _ _ | rangeTo _
          | rangeFrom _ | range _ _
          | optionVal _ | bool _ | char _ | ordering _ | unit | enumVal _ _
          | tuple _ | array _ | bytes _ | adtVal _ _ | dynPtr _ _ | dynMeta _ =>
            cases a1 <;> (change False at hSafe; exact False.elim hSafe)
          | ptr pv =>
            cases a1 with
            | ptr _ | slicePtr _ _ | vec _ _ _ | boxPtr _ _ | rangeTo _
            | rangeFrom _ | range _ _
            | optionVal _ | bool _ | char _ | ordering _ | unit | enumVal _ _
            | tuple _ | array _ | bytes _ | adtVal _ _ | dynPtr _ _ | dynMeta _ =>
              exact False.elim hSafe
            | scalar sv =>
              dsimp only at hSafe
              cases hAid : pv.allocId with
              | none => rw [hAid] at hSafe; exact False.elim hSafe
              | some aid =>
                rw [hAid] at hSafe
                dsimp only at hSafe
                match hSafe with
                | ⟨a, hFind, hLive, hMut, hBounds, hAlign⟩ =>
                  have hCheck : checkValV2 (.scalar sv) (.int .i64 false) = true := by
                    have hBool :
                        (checkValV2 (.ptr pv) (.rawPtr .mut (.int .i64 false)) &&
                          (checkValV2 (.scalar sv) (.int .i64 false) && true)) = true :=
                      hArgsMatch
                    cases h1 : checkValV2 (.ptr pv) (.rawPtr .mut (.int .i64 false)) with
                    | false => rw [h1] at hBool; cases hBool
                    | true =>
                      rw [h1] at hBool
                      cases h2 : checkValV2 (.scalar sv) (.int .i64 false) with
                      | false => rw [h2] at hBool; cases hBool
                      | true => rfl
                  match storeNonnullU64_ok cm pv aid a sv hCheck hFind hLive hMut hBounds hAlign with
                  | ⟨m', hStore⟩ =>
                    have hEntryEq1 :
                        entryMemoryForArgsV2 cm
                          ((Captured.body_1.locals.drop 1).take Captured.body_1.argumentCount)
                          [.ptr pv, .scalar sv] = entryMemoryWithCaller cm := by
                      apply entryMemoryForArgsV2_eq_entryMemoryWithCaller
                      simp only [maxValPtrAllocIdList, maxValPtrAllocId]
                      rw [hAid]
                      dsimp only [Option.getD]
                      rw [nat_max_zero 0, nat_max_zero aid]
                      exact entryMemoryWithCaller_nextAllocId_ge_succ hFind
                    have hStep0 :
                        initStateV2 (entryProgForBody Captured.program 1)
                          ⟨[.ptr pv, .scalar sv], cm⟩ =
                          .ok (stateV2
                            (frameV2 1 0 0
                              [.immediate (some .unit),
                               .immediate (some (.ptr pv)),
                               .immediate (some (.scalar sv)),
                               .dead])
                            cm (entryMemoryWithCaller cm)) := by
                      have hInit := initStateV2_ok_of (p := entryProgForBody Captured.program 1)
                        (q := ⟨[.ptr pv, .scalar sv], cm⟩) (body := Captured.body_1)
                        rfl rfl hCallerValid rfl rfl rfl rfl rfl rfl rfl rfl
                        hArgsMatch hRefs hDisj
                      have hLocInit :
                          initLocalsLoop Captured.body_1 [.ptr pv, .scalar sv] 0 Captured.body_1.locals =
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .dead] := rfl
                      rw [hEntryEq1, hLocInit] at hInit
                      exact hInit
                    have hStep1 : evalStepV2 (entryProgForBody Captured.program 1)
                        (stateV2
                          (frameV2 1 0 0
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .dead])
                          cm (entryMemoryWithCaller cm)) =
                        .step (stateV2
                          (frameV2 1 0 1
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .immediate none])
                          cm (entryMemoryWithCaller cm)) :=
                      evalStepV2_storageLive rfl rfl rfl rfl rfl rfl rfl
                    have hStep2 : evalStepV2 (entryProgForBody Captured.program 1)
                        (stateV2
                          (frameV2 1 0 1
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .immediate none])
                          cm (entryMemoryWithCaller cm)) =
                        .step (stateV2
                          (frameV2 1 0 2
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .immediate (some (.scalar sv))])
                          cm (entryMemoryWithCaller cm)) :=
                      evalStepV2_assign_local rfl rfl rfl rfl rfl
                        (writePlaceDestV2_immediate_ok
                          (locals := [.immediate (some .unit),
                            .immediate (some (.ptr pv)),
                            .immediate (some (.scalar sv)),
                            .immediate none])
                          hCheck rfl rfl)
                    have hWriteDeref :
                        writePlaceDestV2
                          [.immediate (some .unit),
                           .immediate (some (.ptr pv)),
                           .immediate (some (.scalar sv)),
                           .immediate none]
                          (entryMemoryWithCaller cm)
                          (.deref (.int .i64 false) ⟨8, 3⟩ pv)
                          (.int .i64 false) (.scalar sv) =
                        .ok
                          ([.immediate (some .unit),
                            .immediate (some (.ptr pv)),
                            .immediate (some (.scalar sv)),
                            .immediate none], m') :=
                      writePlaceDestV2_deref_ok hCheck hAid hFind hLive hMut hStore
                    have hStep3 : evalStepV2 (entryProgForBody Captured.program 1)
                        (stateV2
                          (frameV2 1 0 2
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .immediate (some (.scalar sv))])
                          cm (entryMemoryWithCaller cm)) =
                        .step (stateV2
                          (frameV2 1 0 3
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .immediate none])
                          cm m') := by
                      rw [evalStepV2_stmt rfl rfl rfl]
                      unfold evalStatementV2
                      dsimp only
                      rw [show placeStaticTyV2 Captured.body_1.locals ⟨1, [.deref]⟩ =
                          some (.int .i64 false) from rfl]
                      dsimp only
                      rw [show resolvePlaceDestV2 Captured.body_1.locals
                          [.immediate (some .unit),
                           .immediate (some (.ptr pv)),
                           .immediate (some (.scalar sv)),
                           .immediate (some (.scalar sv))]
                          (entryMemoryWithCaller cm) ⟨1, [.deref]⟩ (.int .i64 false) =
                          .ok (.deref (.int .i64 false) ⟨8, 3⟩ pv) from rfl]
                      dsimp only
                      rw [show evalRvalueV2 Captured.body_1.locals
                          [.immediate (some .unit),
                           .immediate (some (.ptr pv)),
                           .immediate (some (.scalar sv)),
                           .immediate (some (.scalar sv))]
                          (entryMemoryWithCaller cm) (.int .i64 false)
                          (.use (.move ⟨3, []⟩)) Captured.body_1.vtables =
                          .ok (.scalar sv,
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .immediate none],
                            entryMemoryWithCaller cm) from rfl]
                      dsimp only
                      rw [hWriteDeref]
                      dsimp only
                      rw [show checkAssignCopyHazardV2 Captured.body_1.locals
                          [.immediate (some .unit),
                           .immediate (some (.ptr pv)),
                           .immediate (some (.scalar sv)),
                           .immediate (some (.scalar sv))]
                          (entryMemoryWithCaller cm)
                          (.deref (.int .i64 false) ⟨8, 3⟩ pv)
                          (.int .i64 false)
                          (.use (.move ⟨3, []⟩)) = .ok () from rfl]
                    have hStep4 : evalStepV2 (entryProgForBody Captured.program 1)
                        (stateV2
                          (frameV2 1 0 3
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .immediate none])
                          cm m') =
                        .step (stateV2
                          (frameV2 1 0 4
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .dead])
                          cm m') :=
                      evalStepV2_storageDead rfl rfl rfl rfl rfl rfl rfl
                    have hStep5 : evalStepV2 (entryProgForBody Captured.program 1)
                        (stateV2
                          (frameV2 1 0 4
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .dead])
                          cm m') =
                        .step (stateV2
                          (frameV2 1 0 5
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .dead])
                          cm m') :=
                      evalStepV2_assign_local rfl rfl rfl rfl rfl
                        (writePlaceDestV2_immediate_ok
                          (locals := [.immediate (some .unit),
                            .immediate (some (.ptr pv)),
                            .immediate (some (.scalar sv)),
                            .dead])
                          rfl rfl rfl)
                    have hRetMem :
                        extractReturnMemoryV2 cm m'
                          [.immediate (some .unit),
                           .immediate (some (.ptr pv)),
                           .immediate (some (.scalar sv)),
                           .dead] =
                        extractCallerMemory cm m' :=
                      extractReturnMemoryV2_of_sub _
                        (storeIndirectV2_allocIds hStore (fun _ ha => mem_allocIdsOf ha))
                    have hStep6 : evalStepV2 (entryProgForBody Captured.program 1)
                        (stateV2
                          (frameV2 1 0 5
                            [.immediate (some .unit),
                             .immediate (some (.ptr pv)),
                             .immediate (some (.scalar sv)),
                             .dead])
                          cm m') =
                        .done (.returned ⟨.unit, extractCallerMemory cm m'⟩) := by
                      have hRet := evalStepV2_return_ok
                        (p := entryProgForBody Captured.program 1)
                        (body := Captured.body_1)
                        (bb := {
                          statements := [
                            .storageLive 3,
                            .assign ⟨3, []⟩ (.use (.copy ⟨2, []⟩)),
                            .assign ⟨1, [.deref]⟩ (.use (.move ⟨3, []⟩)),
                            .storageDead 3,
                            .assign ⟨0, []⟩ (.use (.constant ⟨.unit, .zeroSized⟩))
                          ],
                          terminator := .return_,
                          cleanup := false
                        })
                        (defId := 1) (b := 0) (i := 5)
                        (l := [.immediate (some .unit),
                               .immediate (some (.ptr pv)),
                               .immediate (some (.scalar sv)),
                               .dead])
                        (cm := cm) (m := m') (retTy := .unit) (retVal := .unit)
                        rfl rfl rfl rfl rfl rfl rfl rfl rfl rfl rfl
                      rw [hRetMem] at hRet
                      exact hRet
                    have hRes := wellFormed_and_behaviorV2_of_runsV2 hStep0
                      (runsV2_step hStep1
                        (runsV2_step hStep2
                          (runsV2_step hStep3
                            (runsV2_step hStep4
                              (runsV2_step hStep5
                                (runsV2_done hStep6 rfl))))))
                    refine ⟨hRes.1, ?_⟩
                    dsimp only
                    rw [hAid]
                    exact ⟨m', hStore, hRes.2⟩

public theorem verify : Expected.claim := by
  refine ⟨rfl, rfl, rfl, rfl, rfl, rfl, ?_, ?_⟩
  · intro defId body hFound
    cases defId with
    | zero =>
      have hEq : Captured.body_0 = body := Option.some.inj hFound
      subst hEq
      refine ⟨hFound, rfl, fun q hValid hSafe => ?_⟩
      exact (readNonnullU64_correct q hValid (hSafe rfl)).1
    | succ defId1 =>
      cases defId1 with
      | zero =>
        have hEq : Captured.body_1 = body := Option.some.inj hFound
        subst hEq
        refine ⟨hFound, rfl, fun q hValid hSafe => ?_⟩
        have hSafe' : Spec.writeNonnullU64Safety q := by
          have hSpec := hSafe rfl
          change (if Spec.writeNonnullU64Identity = Spec.readNonnullU64Identity then
              Spec.readNonnullU64Safety q
            else if Spec.writeNonnullU64Identity = Spec.writeNonnullU64Identity then
              Spec.writeNonnullU64Safety q
            else False) at hSpec
          rw [ite_eq_right (by decide), ite_eq_left rfl] at hSpec
          exact hSpec
        exact (writeNonnullU64_correct q hValid hSafe').1
      | succ _ => cases hFound
  · refine ⟨⟨rfl, fun q hValid hSafe => ?_⟩, ⟨rfl, fun q hValid hSafe => ?_⟩⟩
    · exact (readNonnullU64_correct q hValid hSafe).2
    · exact (writeNonnullU64_correct q hValid hSafe).2

end Proof
