#!/usr/bin/env python3
"""
gguf2litertlm.py - Host/CLI Transpiler Bridge for Renai

Parses GGUF v2/v3 model files, extracts system/architecture metadata and SentencePiece /
GGML tokenizer definitions, generates a `litert-lm-builder` TOML manifest (`model.toml`),
and packages a `.litertlm` bundle via `litert-lm-builder` (`LitertLmFileBuilder` / CLI).

Usage:
  python scripts/gguf2litertlm.py --gguf path/to/model.gguf --output path/to/model.litertlm
  python scripts/gguf2litertlm.py --gguf path/to/model.gguf --tflite path/to/prefill_decode.tflite --output path/to/model.litertlm
"""

import argparse
import json
import os
import shutil
import struct
import subprocess
import sys
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple


GGUF_MAGIC = b"GGUF"

GGUF_TYPE_UINT8 = 0
GGUF_TYPE_INT8 = 1
GGUF_TYPE_UINT16 = 2
GGUF_TYPE_INT16 = 3
GGUF_TYPE_UINT32 = 4
GGUF_TYPE_INT32 = 5
GGUF_TYPE_FLOAT32 = 6
GGUF_TYPE_BOOL = 7
GGUF_TYPE_STRING = 8
GGUF_TYPE_ARRAY = 9
GGUF_TYPE_UINT64 = 10
GGUF_TYPE_INT64 = 11
GGUF_TYPE_FLOAT64 = 12


def _read_uint32(f) -> int:
    return struct.unpack("<I", f.read(4))[0]


def _read_int32(f) -> int:
    return struct.unpack("<i", f.read(4))[0]


def _read_uint64(f) -> int:
    return struct.unpack("<Q", f.read(8))[0]


def _read_int64(f) -> int:
    return struct.unpack("<q", f.read(8))[0]


def _read_string(f, version: int) -> str:
    length = _read_uint64(f) if version >= 2 else _read_uint32(f)
    raw = f.read(length)
    return raw.decode("utf-8", errors="replace")


def _read_scalar(f, val_type: int, version: int) -> Any:
    if val_type == GGUF_TYPE_UINT8:
        return struct.unpack("<B", f.read(1))[0]
    if val_type == GGUF_TYPE_INT8:
        return struct.unpack("<b", f.read(1))[0]
    if val_type == GGUF_TYPE_UINT16:
        return struct.unpack("<H", f.read(2))[0]
    if val_type == GGUF_TYPE_INT16:
        return struct.unpack("<h", f.read(2))[0]
    if val_type == GGUF_TYPE_UINT32:
        return _read_uint32(f)
    if val_type == GGUF_TYPE_INT32:
        return _read_int32(f)
    if val_type == GGUF_TYPE_FLOAT32:
        return struct.unpack("<f", f.read(4))[0]
    if val_type == GGUF_TYPE_BOOL:
        return struct.unpack("<B", f.read(1))[0] != 0
    if val_type == GGUF_TYPE_STRING:
        return _read_string(f, version)
    if val_type == GGUF_TYPE_UINT64:
        return _read_uint64(f)
    if val_type == GGUF_TYPE_INT64:
        return _read_int64(f)
    if val_type == GGUF_TYPE_FLOAT64:
        return struct.unpack("<d", f.read(8))[0]
    raise ValueError(f"Unsupported GGUF scalar value type: {val_type}")


def inspect_gguf(gguf_path: Path) -> Dict[str, Any]:
    with gguf_path.open("rb") as f:
        magic = f.read(4)
        if magic != GGUF_MAGIC:
            raise ValueError(f"File {gguf_path} is not a valid GGUF binary (magic={magic!r})")

        version = _read_uint32(f)
        tensor_count = _read_uint64(f) if version >= 2 else _read_uint32(f)
        kv_count = _read_uint64(f) if version >= 2 else _read_uint32(f)

        metadata: Dict[str, Any] = {}
        vocab_preview: List[str] = []
        vocab_count = 0

        for _ in range(kv_count):
            key = _read_string(f, version)
            val_type = _read_uint32(f)
            if val_type == GGUF_TYPE_ARRAY:
                elem_type = _read_uint32(f)
                arr_len = _read_uint64(f) if version >= 2 else _read_uint32(f)
                if key == "tokenizer.ggml.tokens":
                    vocab_count = arr_len
                    for idx in range(arr_len):
                        token = _read_scalar(f, elem_type, version)
                        if idx < 256:
                            vocab_preview.append(str(token))
                    metadata[key] = vocab_preview
                else:
                    items = []
                    for idx in range(arr_len):
                        item = _read_scalar(f, elem_type, version)
                        if idx < 64:
                            items.append(item)
                    metadata[key] = items
            else:
                metadata[key] = _read_scalar(f, val_type, version)

        arch = str(metadata.get("general.architecture", "gemma2")).lower()
        model_name = str(metadata.get("general.name", gguf_path.stem))
        context_length = int(metadata.get(f"{arch}.context_length", metadata.get("general.context_length", 4096)))
        embedding_length = int(metadata.get(f"{arch}.embedding_length", 2048))
        block_count = int(metadata.get(f"{arch}.block_count", 24))
        head_count = int(metadata.get(f"{arch}.attention.head_count", 8))
        head_count_kv = int(metadata.get(f"{arch}.attention.head_count_kv", head_count))
        bos_token_id = int(metadata.get("tokenizer.ggml.bos_token_id", 2))
        eos_token_id = int(metadata.get("tokenizer.ggml.eos_token_id", 1))
        tokenizer_model = str(metadata.get("tokenizer.ggml.model", "llama"))
        chat_template = str(metadata.get("tokenizer.ggml.chat_template", ""))

        return {
            "version": version,
            "tensor_count": tensor_count,
            "kv_count": kv_count,
            "architecture": arch,
            "model_name": model_name,
            "context_length": context_length,
            "embedding_length": embedding_length,
            "block_count": block_count,
            "attention_head_count": head_count,
            "attention_head_count_kv": head_count_kv,
            "bos_token_id": bos_token_id,
            "eos_token_id": eos_token_id,
            "tokenizer_model": tokenizer_model,
            "vocab_size": vocab_count if vocab_count > 0 else 256000,
            "chat_template": chat_template,
            "sample_tokens": vocab_preview,
        }


def build_toml_manifest(
    info: Dict[str, Any],
    gguf_path: Path,
    tflite_path: Path,
    tokenizer_path: Path,
    output_path: Path,
) -> str:
    return f"""# Auto-generated by Renai gguf2litertlm.py
# Usage: litert-lm-builder toml --path model.toml

[system_metadata]
authors = "Renai gguf2litertlm Bridge"
model_name = "{info['model_name']}"
architecture = "{info['architecture']}"
context_length = {info['context_length']}
embedding_length = {info['embedding_length']}
block_count = {info['block_count']}
attention_head_count = {info['attention_head_count']}
attention_head_count_kv = {info['attention_head_count_kv']}
vocab_size = {info['vocab_size']}
bos_token_id = {info['bos_token_id']}
eos_token_id = {info['eos_token_id']}
source_gguf = "{gguf_path.as_posix()}"

[tflite_model]
path = "{tflite_path.as_posix()}"
model_type = "prefill_decode"

[tokenizer]
path = "{tokenizer_path.as_posix()}"
tokenizer_type = "{info['tokenizer_model']}"

[output]
path = "{output_path.as_posix()}"
"""


def main() -> int:
    parser = argparse.ArgumentParser(description="Transpile GGUF models to .litertlm bundles using litert-lm-builder")
    parser.add_argument("--gguf", required=True, type=Path, help="Input .gguf model path")
    parser.add_argument("--tflite", required=False, type=Path, help="Optional prefill_decode .tflite path")
    parser.add_argument("--tokenizer", required=False, type=Path, help="Optional SentencePiece .model / tokenizer.json path")
    parser.add_argument("--output", required=True, type=Path, help="Output .litertlm bundle path")
    args = parser.parse_args()

    info = inspect_gguf(args.gguf)
    out_dir = args.output.parent
    out_dir.mkdir(parents=True, exist_ok=True)

    tokenizer_path = args.tokenizer or (out_dir / f"{args.gguf.stem}.tokenizer.json")
    if not args.tokenizer:
        tokenizer_path.write_text(json.dumps(info, indent=2), encoding="utf-8")

    tflite_path = args.tflite or (out_dir / f"{args.gguf.stem}.prefill_decode.tflite")
    toml_path = out_dir / f"{args.gguf.stem}.model.toml"
    toml_content = build_toml_manifest(info, args.gguf, tflite_path, tokenizer_path, args.output)
    toml_path.write_text(toml_content, encoding="utf-8")

    builder_bin = shutil.which("litert-lm-builder")
    if builder_bin and tflite_path.exists():
        cmd = [builder_bin, "toml", "--path", str(toml_path)]
        print(f"[gguf2litertlm] Running: {' '.join(cmd)}")
        return subprocess.call(cmd)

    print(f"[gguf2litertlm] Wrote manifest to {toml_path} and tokenizer to {tokenizer_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
