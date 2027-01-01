module
prelude
public import Expected
import Anneal.MirWp
import Anneal.AiPcc.MirPcc

namespace Proof

open Trusted.MirAst Trusted.MirSemantics Anneal.MirWp Anneal.AiPcc

set_option maxRecDepth 2048

private theorem execAbi :
    execProg (entryProgForBody Captured.program 19) 4 { args := [] }
      (fun out => out = Spec.expectedAbiVersion) := rfl

private theorem abiCorrect :
    let ep := entryProgForBody Captured.program 19
    let q : Query := { args := [] }
    SatisfiesPost ep q (fun out => out = Spec.expectedAbiVersion) ∧
      (¬ Diverges ep q) ∧ Behavior ep q Spec.expectedAbiVersion := by
  have ⟨post, term, out, ret, eq⟩ :=
    wellFormed_and_spec_of_wp (entryProgForBody Captured.program 19)
      { args := [] } 4 (fun out => out = Spec.expectedAbiVersion)
      (wpProg_of_execProg execAbi)
  exact ⟨post, term, eq ▸ ret⟩

private theorem execDetached :
    execProg (entryProgForBody Captured.program 13) 16
      { args := [Spec.u8Val 3, .bool true, .bool false] }
      (fun out => out = .returned ⟨.bool false, ⟨[]⟩⟩) := rfl

private theorem detachedCorrect :
    Behavior (entryProgForBody Captured.program 13)
      { args := [Spec.u8Val 3, .bool true, .bool false] }
      (.returned ⟨.bool false, ⟨[]⟩⟩) := by
  have ⟨_, _, out, ret, eq⟩ :=
    wellFormed_and_spec_of_wp (entryProgForBody Captured.program 13)
      { args := [Spec.u8Val 3, .bool true, .bool false] } 16
      (fun out => out = .returned ⟨.bool false, ⟨[]⟩⟩)
      (wpProg_of_execProg execDetached)
  exact eq ▸ ret

private theorem execZeroEpoch :
    execProg (entryProgForBody Captured.program 14) 16
      { args := [Spec.u64Val 0, Spec.u64Val 0] }
      (fun out => out = .returned ⟨.bool false, ⟨[]⟩⟩) := rfl

private theorem zeroEpochCorrect :
    Behavior (entryProgForBody Captured.program 14)
      { args := [Spec.u64Val 0, Spec.u64Val 0] }
      (.returned ⟨.bool false, ⟨[]⟩⟩) := by
  have ⟨_, _, out, ret, eq⟩ :=
    wellFormed_and_spec_of_wp (entryProgForBody Captured.program 14)
      { args := [Spec.u64Val 0, Spec.u64Val 0] } 16
      (fun out => out = .returned ⟨.bool false, ⟨[]⟩⟩)
      (wpProg_of_execProg execZeroEpoch)
  exact eq ▸ ret

private theorem execZeroSurfaceEpoch :
    execProg (entryProgForBody Captured.program 15) 16
      { args := [Spec.u64Val 0, Spec.u64Val 0] }
      (fun out => out = .returned ⟨.bool false, ⟨[]⟩⟩) := rfl

private theorem zeroSurfaceEpochCorrect :
    Behavior (entryProgForBody Captured.program 15)
      { args := [Spec.u64Val 0, Spec.u64Val 0] }
      (.returned ⟨.bool false, ⟨[]⟩⟩) := by
  have ⟨_, _, out, ret, eq⟩ :=
    wellFormed_and_spec_of_wp (entryProgForBody Captured.program 15)
      { args := [Spec.u64Val 0, Spec.u64Val 0] } 16
      (fun out => out = .returned ⟨.bool false, ⟨[]⟩⟩)
      (wpProg_of_execProg execZeroSurfaceEpoch)
  exact eq ▸ ret

private theorem execStall :
    execProg (entryProgForBody Captured.program 1) 32
      { args := [Spec.i64Val (BitVec.ofNat 128 100000), Spec.i64Val (BitVec.ofNat 128 100000), Spec.u64Val 4000, .bool true] }
      (fun out => out = .returned ⟨Spec.u8Val 3, ⟨[]⟩⟩) := rfl

private theorem stallCorrect :
    Behavior (entryProgForBody Captured.program 1)
      { args := [Spec.i64Val (BitVec.ofNat 128 100000), Spec.i64Val (BitVec.ofNat 128 100000), Spec.u64Val 4000, .bool true] }
      (.returned ⟨Spec.u8Val 3, ⟨[]⟩⟩) := by
  have ⟨_, _, out, ret, eq⟩ :=
    wellFormed_and_spec_of_wp (entryProgForBody Captured.program 1)
      { args := [Spec.i64Val (BitVec.ofNat 128 100000), Spec.i64Val (BitVec.ofNat 128 100000), Spec.u64Val 4000, .bool true] } 32
      (fun out => out = .returned ⟨Spec.u8Val 3, ⟨[]⟩⟩)
      (wpProg_of_execProg execStall)
  exact eq ▸ ret

private theorem execClampExtreme :
    execProg (entryProgForBody Captured.program 0) 80
      { args := [Spec.i64Val (BitVec.ofNat 128 0x7FFFFFFFFFFFFFFF), Spec.i64Val (BitVec.ofNat 128 0x8000000000000000)] }
      (fun out => out = .returned ⟨Spec.i64Val (BitVec.ofNat 128 500000), ⟨[]⟩⟩) := rfl

private theorem clampExtremeCorrect :
    Behavior (entryProgForBody Captured.program 0)
      { args := [Spec.i64Val (BitVec.ofNat 128 0x7FFFFFFFFFFFFFFF), Spec.i64Val (BitVec.ofNat 128 0x8000000000000000)] }
      (.returned ⟨Spec.i64Val (BitVec.ofNat 128 500000), ⟨[]⟩⟩) := by
  have ⟨_, _, out, ret, eq⟩ :=
    wellFormed_and_spec_of_wp (entryProgForBody Captured.program 0)
      { args := [Spec.i64Val (BitVec.ofNat 128 0x7FFFFFFFFFFFFFFF), Spec.i64Val (BitVec.ofNat 128 0x8000000000000000)] } 80
      (fun out => out = .returned ⟨Spec.i64Val (BitVec.ofNat 128 500000), ⟨[]⟩⟩)
      (wpProg_of_execProg execClampExtreme)
  exact eq ▸ ret

private theorem execNextGenWrap :
    execProg (entryProgForBody Captured.program 5) 12
      { args := [Spec.u32Val 0xFFFFFFFF] }
      (fun out => out = .returned ⟨Spec.u32Val 1, ⟨[]⟩⟩) := rfl

private theorem nextGenWrapCorrect :
    Behavior (entryProgForBody Captured.program 5)
      { args := [Spec.u32Val 0xFFFFFFFF] }
      (.returned ⟨Spec.u32Val 1, ⟨[]⟩⟩) := by
  have ⟨_, _, out, ret, eq⟩ :=
    wellFormed_and_spec_of_wp (entryProgForBody Captured.program 5)
      { args := [Spec.u32Val 0xFFFFFFFF] } 12
      (fun out => out = .returned ⟨Spec.u32Val 1, ⟨[]⟩⟩)
      (wpProg_of_execProg execNextGenWrap)
  exact eq ▸ ret

private theorem execViewportLeftZero :
    execProg (entryProgForBody Captured.program 16) 24
      { args := [Spec.u32Val 2400, Spec.u32Val 0] }
      (fun out => out = .returned ⟨Spec.u32Val 0, ⟨[]⟩⟩) := rfl

private theorem viewportLeftZeroCorrect :
    Behavior (entryProgForBody Captured.program 16)
      { args := [Spec.u32Val 2400, Spec.u32Val 0] }
      (.returned ⟨Spec.u32Val 0, ⟨[]⟩⟩) := by
  have ⟨_, _, out, ret, eq⟩ :=
    wellFormed_and_spec_of_wp (entryProgForBody Captured.program 16)
      { args := [Spec.u32Val 2400, Spec.u32Val 0] } 24
      (fun out => out = .returned ⟨Spec.u32Val 0, ⟨[]⟩⟩)
      (wpProg_of_execProg execViewportLeftZero)
  exact eq ▸ ret

private theorem v0 : BodyVerified Captured.program 0 Captured.body_0 (Spec.specs.safety Captured.body_0.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v1 : BodyVerified Captured.program 1 Captured.body_1 (Spec.specs.safety Captured.body_1.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v2 : BodyVerified Captured.program 2 Captured.body_2 (Spec.specs.safety Captured.body_2.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v3 : BodyVerified Captured.program 3 Captured.body_3 (Spec.specs.safety Captured.body_3.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v4 : BodyVerified Captured.program 4 Captured.body_4 (Spec.specs.safety Captured.body_4.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v5 : BodyVerified Captured.program 5 Captured.body_5 (Spec.specs.safety Captured.body_5.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v6 : BodyVerified Captured.program 6 Captured.body_6 (Spec.specs.safety Captured.body_6.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

set_option maxHeartbeats 800000 in
private theorem v7 : BodyVerified Captured.program 7 Captured.body_7 (Spec.specs.safety Captured.body_7.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

set_option maxHeartbeats 800000 in
private theorem v8 : BodyVerified Captured.program 8 Captured.body_8 (Spec.specs.safety Captured.body_8.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v9 : BodyVerified Captured.program 9 Captured.body_9 (Spec.specs.safety Captured.body_9.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v10 : BodyVerified Captured.program 10 Captured.body_10 (Spec.specs.safety Captured.body_10.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v11 : BodyVerified Captured.program 11 Captured.body_11 (Spec.specs.safety Captured.body_11.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v12 : BodyVerified Captured.program 12 Captured.body_12 (Spec.specs.safety Captured.body_12.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v13 : BodyVerified Captured.program 13 Captured.body_13 (Spec.specs.safety Captured.body_13.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v14 : BodyVerified Captured.program 14 Captured.body_14 (Spec.specs.safety Captured.body_14.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v15 : BodyVerified Captured.program 15 Captured.body_15 (Spec.specs.safety Captured.body_15.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v16 : BodyVerified Captured.program 16 Captured.body_16 (Spec.specs.safety Captured.body_16.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v17 : BodyVerified Captured.program 17 Captured.body_17 (Spec.specs.safety Captured.body_17.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v18 : BodyVerified Captured.program 18 Captured.body_18 (Spec.specs.safety Captured.body_18.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

private theorem v19 : BodyVerified Captured.program 19 Captured.body_19 (Spec.specs.safety Captured.body_19.identity) :=
  AutoProve.bodyVerified_of_autoVerifyAcyclic rfl rfl rfl

public theorem verify : Expected.claim := by
  refine ⟨rfl, rfl, rfl, rfl, rfl, rfl, ?_, ?_⟩
  · intro id body found
    cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v0
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v1
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v2
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v3
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v4
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v5
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v6
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v7
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v8
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v9
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v10
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v11
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v12
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v13
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v14
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v15
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v16
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v17
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v18
    | succ id => cases id with
    | zero => have h := Option.some.inj found.symm; subst h; exact v19
    | succ _ => cases found
  · exact ⟨abiCorrect, detachedCorrect, zeroEpochCorrect, zeroSurfaceEpochCorrect, stallCorrect, clampExtremeCorrect, nextGenWrapCorrect, viewportLeftZeroCorrect⟩

end Proof
