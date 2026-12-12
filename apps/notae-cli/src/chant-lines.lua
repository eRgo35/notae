-- Ships every line of the finished page (box 255) as a page of its own.
local HLIST, VLIST = node.id('hlist'), node.id('vlist')
local GLYPH, RULE = node.id('glyph'), node.id('rule')
local SIDE, PAD = tex.sp('10pt'), tex.sp('6pt')

-- Whether a list has anything to see: a page may end in boxes that are empty.
local function has_ink(head)
  for n in node.traverse(head) do
    if n.id == GLYPH or n.id == RULE and n.width ~= 0 then return true end
    if (n.id == HLIST or n.id == VLIST) and has_ink(n.head) then return true end
  end
  return false
end

local function collect(head, out)
  for n in node.traverse(head) do
    if n.id == HLIST and has_ink(n.head) then out[#out + 1] = n
    elseif n.id == VLIST then collect(n.head, out) end
  end
  return out
end

function notae_cut()
  for _, line in ipairs(collect(tex.box[255].head, {})) do
    local copy = node.copy(line)
    -- The first line of a chant is narrower by its initial, which hangs to its left.
    local indent = copy.shift ~= 0 and copy.shift or math.max(0, tex.hsize - copy.width)
    copy.shift = 0
    local left = node.new('kern')
    left.kern, left.next = SIDE + indent, copy
    local row = node.hpack(left, tex.hsize + 2 * SIDE, 'exactly')
    local above, below = node.new('kern'), node.new('kern')
    above.kern, below.kern = PAD, PAD
    above.next, row.next = row, below
    local page = node.vpack(above)
    tex.pagewidth, tex.pageheight = page.width, page.height + page.depth
    tex.hoffset, tex.voffset = -tex.sp('1in'), -tex.sp('1in')
    tex.setbox(0, page)
    tex.shipout(0)
  end
end
