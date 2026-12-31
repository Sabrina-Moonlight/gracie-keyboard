#!/usr/bin/env python3
"""Banco de pruebas de escritura en español.

Uso (desde la raíz del proyecto):  python3 tools/pruebas_escritura/probar.py

No ejecuta el autocorrector (es código nativo del teléfono): dice qué sabe el diccionario
y qué reglas fijas hay, para ver qué casos pueden fallar.
"""
import os
import re

from leer_diccionario import leer

AQUI = os.path.dirname(os.path.abspath(__file__))
RAIZ = os.path.join(AQUI, '..', '..')


def main():
    palabras = leer(os.path.join(RAIZ, 'java/res-large/raw/main_es.dict'))
    with open(os.path.join(RAIZ, 'java/src/org/futo/inputmethod/latin/Suggest.java'), encoding='utf-8') as f:
        codigo = f.read()
    reglas = {a: b.encode().decode('unicode_escape')
              for a, b in re.findall(r'case "(\w+)": fixed = "([^"]+)"', codigo)}
    def textos(trozo):
        return [t.encode().decode('unicode_escape') for t in re.findall(r'"([^"]+)"', trozo)]

    fijas = textos(codigo.split('ACCENT_ALWAYS = {')[1].split('};')[0])
    reglas.update(zip(fijas[::2], fijas[1::2]))
    dedos = textos(codigo.split('TYPO_ALWAYS = {')[1].split('};')[0])
    reglas.update(zip(dedos[::2], dedos[1::2]))
    bloques = codigo.split('ACCENT_AFTER = {')[1].split('};')[0]
    tras = {}
    for previas, pares in re.findall(r'\{"([^"]+)"\},\s*\{(.*?)\}', bloques, re.S):
        pares = textos(pares)
        for previa in previas.split():
            for a, b in zip(pares[::2], pares[1::2]):
                tras[(previa, a)] = b
    pistas = codigo.split('PAST_HINT_WORDS = java.util.Arrays.asList(')[1].split(');')[0]
    pistas = {p.encode().decode('unicode_escape') for p in re.findall(r'"([^"]+)"', pistas)}
    grupos = {}
    with open(os.path.join(AQUI, 'frases.txt'), encoding='utf-8') as f:
        for linea in f:
            linea = linea.strip()
            if not linea or linea.startswith('#'):
                continue
            anterior, escrito, esperado = linea.split('|')
            f_escrito = palabras.get(escrito)
            f_esperado = palabras.get(esperado)
            respetadas = textos(codigo.split('KEPT_INFORMAL = java.util.Arrays.asList(')[1].split(');')[0])
            alargada = re.search(r'(\w)\1\1|^a?(j[aeiou]){2,}j?$', escrito)
            if escrito == esperado and (alargada or escrito in respetadas):
                estado = 'cubierto por regla fija'
            elif escrito == esperado:
                estado = 'bien: el diccionario la conoce' if f_escrito is not None \
                    else 'RIESGO: no la conoce, podría cambiarla'
            elif reglas.get(escrito) == esperado or tras.get((anterior, escrito)) == esperado:
                estado = 'cubierto por regla fija'
            elif anterior in ('mi', 'tu', 'su') and (escrito, esperado) in (('mama', 'mam\u00e1'), ('papa', 'pap\u00e1')):
                estado = 'cubierto por regla fija'
            elif (anterior in pistas and len(escrito) >= 5 and escrito.endswith('e')
                    and esperado == escrito[:-1] + '\u00e9' and f_esperado is not None):
                estado = 'cubierto por regla fija'
            elif ' ' in esperado:
                estado = 'por comprobar en el teléfono (son dos palabras)'
            elif f_esperado is None:
                estado = 'FALLA: el diccionario no conoce la esperada'
            elif f_escrito is None:
                estado = 'por comprobar en el teléfono (lo escrito no existe)'
            else:
                estado = 'DUDOSO: lo escrito también existe (%d contra %d)' % (f_escrito, f_esperado)
            grupos.setdefault(estado.split('(')[0].strip(), []).append(
                '%s %s -> %s: %s' % (anterior, escrito, esperado, estado))
    for nombre, casos in grupos.items():
        print('\n== %s (%d)' % (nombre, len(casos)))
        print('\n'.join(casos))


if __name__ == '__main__':
    main()
