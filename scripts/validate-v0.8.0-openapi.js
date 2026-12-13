'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.resolve(__dirname, '..');
const specifications = [
  {
    file: 'docs/api/v0.8.0-order-api.openapi.json',
    expected: new Map([
      ['O001', ['post', '/api/v1/orders/preview']],
      ['O002', ['post', '/api/v1/orders']],
      ['O003', ['get', '/api/v1/orders']],
      ['O004', ['get', '/api/v1/orders/{orderId}']],
      ['O005', ['post', '/api/v1/orders/{orderId}/cancel']],
    ]),
  },
  {
    file: 'docs/api/v0.8.0-fund-api.openapi.json',
    expected: new Map([
      ['initializeFunds', ['post', '/api/v1/funds/me/initialize']],
      ['getMyFunds', ['get', '/api/v1/funds/me']],
      ['deposit', ['post', '/api/v1/funds/me/deposits']],
      ['withdraw', ['post', '/api/v1/funds/me/withdrawals']],
      ['getMyFundFlows', ['get', '/api/v1/funds/me/flows']],
    ]),
  },
];

let totalOperations = 0;
let totalReferences = 0;
let totalExamples = 0;

function pointer(document, reference) {
  assert.match(reference, /^#\//, 'Expected a local reference: ' + reference);
  return reference.slice(2).split('/').map((part) => part.replace(/~1/g, '/').replace(/~0/g, '~'))
    .reduce((value, key) => {
      assert.ok(value && Object.hasOwn(value, key), 'Unresolved reference: ' + reference);
      return value[key];
    }, document);
}

function dereference(value, document) {
  let current = value;
  let depth = 0;
  while (current && typeof current === 'object' && !Array.isArray(current) && current.$ref) {
    assert.ok(depth++ < 20, 'Reference loop: ' + current.$ref);
    totalReferences += 1;
    current = pointer(document, current.$ref);
  }
  return current;
}

function checkAllReferences(value, document, seen) {
  seen = seen || new Set();
  if (!value || typeof value !== 'object' || seen.has(value)) return;
  seen.add(value);
  if (!Array.isArray(value) && value.$ref) pointer(document, value.$ref);
  for (const child of Object.values(value)) checkAllReferences(child, document, seen);
}

function errorsFor(value, schemaValue, document, trail, refTrail) {
  trail = trail || '$';
  refTrail = refTrail || new Set();
  if (!schemaValue || typeof schemaValue !== 'object') return [];
  const schema = schemaValue.$ref ? pointer(document, schemaValue.$ref) : schemaValue;
  if (schemaValue.$ref) {
    if (refTrail.has(schemaValue.$ref)) return [];
    refTrail = new Set(refTrail).add(schemaValue.$ref);
  }

  const errors = [];
  const add = (message) => errors.push(trail + ': ' + message);
  if (schema.allOf) {
    for (const part of schema.allOf) errors.push(...errorsFor(value, part, document, trail, refTrail));
  }
  if (schema.anyOf) {
    const matching = schema.anyOf.filter((part) => errorsFor(value, part, document, trail, refTrail).length === 0).length;
    if (matching === 0) add('does not match any anyOf schema');
  }
  if (schema.oneOf) {
    const matching = schema.oneOf.filter((part) => errorsFor(value, part, document, trail, refTrail).length === 0).length;
    if (matching !== 1) add('matches ' + matching + ' oneOf schemas');
  }
  if (schema.not && errorsFor(value, schema.not, document, trail, refTrail).length === 0) add('matches a prohibited schema');

  if (value === null && schema.nullable === true) return errors;

  const allowedTypes = Array.isArray(schema.type) ? schema.type : (schema.type ? [schema.type] : []);
  const typeMatches = allowedTypes.length === 0 || allowedTypes.some((type) => {
    if (type === 'null') return value === null;
    if (type === 'object') return value !== null && typeof value === 'object' && !Array.isArray(value);
    if (type === 'array') return Array.isArray(value);
    if (type === 'integer') return Number.isSafeInteger(value);
    if (type === 'number') return typeof value === 'number' && Number.isFinite(value);
    if (type === 'string') return typeof value === 'string';
    if (type === 'boolean') return typeof value === 'boolean';
    return true;
  });
  if (!typeMatches) {
    add('has an unexpected type, expected ' + allowedTypes.join('|'));
    return errors;
  }

  if (value === null && schema.nullable === true) return errors;
  if (schema.const !== undefined && JSON.stringify(value) !== JSON.stringify(schema.const)) add('does not match const');
  if (schema.enum && !schema.enum.some((item) => JSON.stringify(item) === JSON.stringify(value))) add('is outside enum');

  if (typeof value === 'string') {
    if (schema.minLength !== undefined && value.length < schema.minLength) add('is shorter than ' + schema.minLength);
    if (schema.maxLength !== undefined && value.length > schema.maxLength) add('is longer than ' + schema.maxLength);
    if (schema.pattern && !(new RegExp(schema.pattern).test(value))) add('does not match ' + schema.pattern);
    if (schema.format === 'date' && !/^\d{4}-\d{2}-\d{2}$/.test(value)) add('is not an ISO date');
    if (schema.format === 'date-time' && Number.isNaN(Date.parse(value))) add('is not a date-time');
  }

  if (typeof value === 'number') {
    if (schema.minimum !== undefined && value < schema.minimum) add('is below ' + schema.minimum);
    if (schema.maximum !== undefined && value > schema.maximum) add('is above ' + schema.maximum);
    if (schema.exclusiveMinimum !== undefined && value <= schema.exclusiveMinimum) add('is not above ' + schema.exclusiveMinimum);
    if (schema.exclusiveMaximum !== undefined && value >= schema.exclusiveMaximum) add('is not below ' + schema.exclusiveMaximum);
    if (schema.multipleOf !== undefined && Math.abs(value / schema.multipleOf - Math.round(value / schema.multipleOf)) > 1e-10) add('is not a multiple of ' + schema.multipleOf);
  }

  if (Array.isArray(value)) {
    if (schema.minItems !== undefined && value.length < schema.minItems) add('has fewer than ' + schema.minItems + ' items');
    if (schema.maxItems !== undefined && value.length > schema.maxItems) add('has more than ' + schema.maxItems + ' items');
    if (schema.uniqueItems && new Set(value.map((item) => JSON.stringify(item))).size !== value.length) add('has duplicate items');
    if (schema.items) value.forEach((item, index) => errors.push(...errorsFor(item, schema.items, document, trail + '[' + index + ']', refTrail)));
  }

  if (value !== null && typeof value === 'object' && !Array.isArray(value)) {
    for (const required of schema.required || []) if (!Object.hasOwn(value, required)) add('is missing ' + required);
    for (const [key, child] of Object.entries(value)) {
      if (schema.properties && Object.hasOwn(schema.properties, key)) {
        errors.push(...errorsFor(child, schema.properties[key], document, trail + '.' + key, refTrail));
      } else if (schema.additionalProperties === false) {
        add('contains unexpected property ' + key);
      } else if (schema.additionalProperties && typeof schema.additionalProperties === 'object') {
        errors.push(...errorsFor(child, schema.additionalProperties, document, trail + '.' + key, refTrail));
      }
    }
  }
  return errors;
}

function exampleValue(example, document) {
  const resolved = dereference(example, document);
  if (resolved && typeof resolved === 'object' && Object.hasOwn(resolved, 'value')) return resolved.value;
  return resolved;
}

for (const specification of specifications) {
  const filename = path.join(root, specification.file);
  const document = JSON.parse(fs.readFileSync(filename, 'utf8'));
  assert.match(document.openapi, /^3\.0\./, specification.file + ' must use OpenAPI 3.0');
  assert.equal(document.info.version, '0.8.0');
  assert.ok(document.components && document.components.securitySchemes, 'security schemes are required');
  assert.ok(document.security && document.security.length > 0, 'global authentication is required');
  checkAllReferences(document, document);

  const found = new Map();
  for (const [url, pathItemValue] of Object.entries(document.paths)) {
    const pathItem = dereference(pathItemValue, document);
    for (const [method, operationValue] of Object.entries(pathItem)) {
      if (!['get', 'post', 'put', 'patch', 'delete', 'head', 'options', 'trace'].includes(method)) continue;
      const operation = dereference(operationValue, document);
      assert.ok(operation.operationId, 'Missing operationId for ' + method.toUpperCase() + ' ' + url);
      assert.ok(operation.summary && operation.description, 'Missing summary or description for ' + operation.operationId);
      assert.ok(operation.responses && Object.keys(operation.responses).length > 0, 'Missing responses for ' + operation.operationId);
      assert.ok(operation.security || document.security, 'Missing security for ' + operation.operationId);
      found.set(operation.operationId, [method, url]);
      totalOperations += 1;

      const parameters = (operation.parameters || []).map((item) => dereference(item, document));
      const hasOrigin = parameters.some((item) => item.name === 'Origin' && item.in === 'header' && item.required === true);
      if (method === 'post') assert.ok(hasOrigin, 'Missing required Origin for ' + operation.operationId);
      if (method === 'get') assert.ok(!parameters.some((item) => item.name === 'Origin'), 'GET must not require Origin for ' + operation.operationId);

      if (operation.operationId === 'O002') {
        assert.ok(parameters.some((item) => item.name === 'Idempotency-Key' && item.required === true));
        assert.ok(parameters.some((item) => item.name === 'X-Expected-Account-Id' && item.required === true));
      }

      const requestBody = operation.requestBody && dereference(operation.requestBody, document);
      const containers = [];
      if (requestBody && requestBody.content) containers.push(['request', requestBody.content]);
      for (const [status, responseValue] of Object.entries(operation.responses)) {
        const response = dereference(responseValue, document);
        if (response.content) containers.push(['response ' + status, response.content]);
      }
      for (const [where, content] of containers) {
        for (const [mediaType, mediaValue] of Object.entries(content)) {
          const media = dereference(mediaValue, document);
          if (!media.schema) continue;
          const schema = dereference(media.schema, document);
          const examples = media.examples ? Object.entries(media.examples) : [];
          if (media.example !== undefined) examples.push(['default', { value: media.example }]);
          for (const [name, source] of examples) {
            const value = exampleValue(source, document);
            const issues = errorsFor(value, schema, document, where + '.' + mediaType + '.' + name);
            assert.deepEqual(issues, [], specification.file + ' example failed: ' + issues.join('; '));
            totalExamples += 1;
          }
        }
      }
    }
  }

  assert.equal(found.size, specification.expected.size, 'Unexpected operation count in ' + specification.file);
  for (const [operationId, expected] of specification.expected) {
    assert.deepEqual(found.get(operationId), expected, 'Unexpected endpoint for ' + operationId);
  }
}

console.log('Validated ' + totalOperations + ' operations, ' + totalReferences + ' resolved references, and ' + totalExamples + ' JSON examples across O001–O005 and F001–F005.');
