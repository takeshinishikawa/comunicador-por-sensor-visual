"""Quantização dinâmica int8 de uma voz Piper (VITS) para o :lab:f0.

Uso (o build do :lab:f0 chama isto num venv com scripts/voice/requirements-quant.txt):
    python -I quantize_piper_int8.py <entrada fp32 .onnx> <saída int8 .onnx>

Reprodutível: mesmas versões (fixadas com hash) + mesma entrada (SHA-256 conferido no download) dão o mesmo arquivo
(o build confere o SHA-256 da saída). Pesos uint8 (QUInt8, U8U8), como as vozes int8 do sherpa-onnx: na CI (x86) foi
~25% mais rápido que QInt8 com qualidade parecida. Só pesos de Conv/MatMul viram int8 (ConvInteger); ativações são
quantizadas na hora. Nada disto entra no APK: só o .onnx resultante.
"""
import hashlib
import sys

import onnxruntime
from onnxruntime.quantization import QuantType, quantize_dynamic


def main() -> None:
    if len(sys.argv) != 3:
        sys.exit("uso: quantize_piper_int8.py <entrada.onnx> <saida.onnx>")
    src, dst = sys.argv[1], sys.argv[2]
    quantize_dynamic(src, dst, weight_type=QuantType.QUInt8)
    with open(dst, "rb") as f:
        digest = hashlib.sha256(f.read()).hexdigest()
    print(f"onnxruntime {onnxruntime.__version__}: {dst} sha256={digest}")


if __name__ == "__main__":
    main()
