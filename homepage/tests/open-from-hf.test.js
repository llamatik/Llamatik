// Run with: node --test homepage/tests
const test = require('node:test');
const assert = require('node:assert');
const { read, query, validRepo, validFile } = require('../static/js/open-from-hf.js');

test('a repository alone', () => {
  assert.deepStrictEqual(read('?model=Qwen/Qwen3-4B-GGUF'), { model: 'Qwen/Qwen3-4B-GGUF', file: null });
});

test('a repository and a file, encoded the way Hugging Face sends them', () => {
  assert.deepStrictEqual(read('?model=Qwen%2FQwen3-4B-GGUF&file=Q4_K_M%2Fmodel.gguf'), { model: 'Qwen/Qwen3-4B-GGUF', file: 'Q4_K_M/model.gguf' });
  assert.deepStrictEqual(read('?file=a.gguf&model=a/b'), { model: 'a/b', file: 'a.gguf' });
});

test('missing, invalid, duplicate and unexpected parameters are refused', () => {
  for (const q of ['', '?', '?file=a.gguf', '?model=', '?model=nope', '?model=a/b&model=c/d', '?model=a/b&x=1', '?model=a/b&file=a.gguf&file=b.gguf',
    '?model=../etc/passwd', '?model=a/b/c', '?model=a/b&file=../x.gguf', '?model=a/b&file=/etc/x.gguf', '?model=a/b&file=x.bin', '?model=a/b&file=a%5Cb.gguf',
    '?model=a/b&url=https://evil.example/x.gguf', '?model=' + 'a'.repeat(3000) + '/b']) {
    assert.strictEqual(read(q), null, q);
  }
});

test('markup in a parameter is never accepted as a model or a file', () => {
  for (const q of ['?model=<script>alert(1)</script>/x', '?model=a/b&file=<img src=x onerror=1>.gguf', '?model=a/b"onmouseover="1', "?model=a/b'><b>"]) {
    assert.strictEqual(read(q), null, q);
  }
});

test('the same rules as the app for repository ids and files', () => {
  assert.ok(validRepo('unsloth/Qwen3-4B-Instruct-2507-GGUF'));
  assert.ok(!validRepo('a--b/c'));
  assert.ok(!validRepo('a/b..c'));
  assert.ok(validFile('Q4_K_M/model-00001-of-00002.gguf'));
  assert.ok(!validFile('a//b.gguf'));
  assert.ok(!validFile('.gguf/'));
});

test('the link to the app carries the validated request, encoded', () => {
  assert.strictEqual(query({ model: 'a/b', file: 'Q4/x y.gguf' }), 'model=a%2Fb&file=Q4%2Fx%20y.gguf');
});
