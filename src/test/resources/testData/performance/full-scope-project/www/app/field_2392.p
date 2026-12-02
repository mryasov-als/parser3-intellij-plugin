# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3651[src][locals]
$f[^file::load[text;$src]]
$data[^json:parse[^taint[as-is][$f.text]]]
$data[$data.field_3652.0.field_2359]

$last[^data.at[last]]

$field_3653(^math:round($last.TestType_3654))
$field_1058(30)
^while($field_3653%$field_1058){
	^field_3653.inc[]
}
$field_87[^hash::create[]]
$field_1852(0)
^while($field_1852 < $field_3653){
	$field_87.[$field_1852][
		$.field_43($field_1852)
		$.field_2819[^field_3655[$field_1852]]
		$.end($field_1852 + $field_1058)
		$.list[^hash::create[]]
	]
	^field_1852.inc($field_1058)
}

^data.foreach[;v]{
	$field_371(^math:round($v.TestType_3654))
	^field_87.foreach[;field_2062]{
		^if($field_2062.field_43 <= $field_371 && $field_2062.end > $field_371){
			$field_2062.list.[^field_2062.list._count[]][
				^v.TestType_3656.foreach[field_2184;field_2185]{
					$.[$field_2185.TestType_3657]($field_2185.TestType_3658)
				}
			]
		}
	}
}

$result[^hash::create[]]
^if(!$field_87){^return[$result]}

$f[$field_87.0.list.0]
$em[^hash::create[]]
^f.foreach[k;]{
	$em.[$k][]
}

^field_87.foreach[k;v]{
	$field_371[^hash::create[]]
	^em.foreach[field_2183;]{
		$field_371.[$field_2183](0)
	}
	^if($v.list){
		^v.list.foreach[field_2183;field_2062]{
			^field_2062.foreach[field_2184;field_2185]{
				^field_371.[$field_2184].inc($field_2185)
			}
		}
		^field_371.foreach[field_3659;field_3660]{
			$field_371.[$field_3659]($field_3660 / ^v.list.count[])
		}
	}
	$result.[$k][
		$.field_2819[$v.field_2819]
		$.list[$field_371]
	]
}

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2821[src][locals]
$f[^file::load[text;$src]]
$json[^json:parse[^taint[as-is][$f.text]]]

$data[$json.response.field_2739]
^if(!$data){
	$result[^hash::create[]]
	^return[$result]
}
$last[^data.at[last]]
$field_3663[^last.field_2740.0.field_1182.at[last]]
$field_3653(^field_3664[$field_3663.field_3665])
$field_1058(30)
^while($field_3653%$field_1058){
	^field_3653.inc[]
}

$field_87[^hash::create[]]
$field_1852(0)
^while($field_1852 < $field_3653){
	$field_87.[$field_1852][
		$.field_43($field_1852)
		$.field_2819[^field_3655[$field_1852]]
		$.end($field_1852 + $field_1058)
		$.list[^hash::create[]]
	]
	^field_1852.inc($field_1058)
}

^data.foreach[;v]{
	$text[$v.field_2740.0.text]
	$w[^v.field_2740.0.field_1182.at[first]]
	$field_371(^field_3664[$w.field_3665])
	^field_87.foreach[;field_2062]{
		^if($field_2062.field_43 <= $field_371 && $field_2062.end > $field_371){
			$field_2062.list.[^field_2062.list._count[]][
				$.field_1852($field_371)
				$.field_2819[^field_3655[$field_371]]
				$.text[$text]
			]
			^break[]
		}
	}
}

^field_87.foreach[k;v]{
	^if(!$v.list){^field_87.delete[$k]}
}
$result[$field_87]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3666[src][locals]
$f[^file::load[text;$src]]
$data[^json:parse[^taint[as-is][$f.text]]]
$data[$data.field_3652.0.field_3667]
$last[^data.at[last]]

$field_3653(^math:round($last.field_3668))
$field_1058(30)
^while($field_3653%$field_1058){
	^field_3653.inc[]
}
$field_87[^hash::create[]]
$field_1852(0)
^while($field_1852 < $field_3653){
	$field_87.[$field_1852][
		$.field_43($field_1852)
		$.field_2819[^field_3655[$field_1852]]
		$.end($field_1852 + $field_1058)
		$.list[^hash::create[]]
	]
	^field_1852.inc($field_1058)
}
^data.foreach[;v]{
	$text[$v.field_3669.0.field_3670]
	$field_371(^math:round($v.field_3668))
	^field_87.foreach[;field_2062]{
		^if($field_2062.field_43 <= $field_371 && $field_2062.end > $field_371){
			$field_2062.list.[^field_2062.list._count[]][
				$.field_1852($field_371)
				$.field_2819[^field_3655[$field_371]]
				$.text[$text]
			]
			^break[]
		}
	}
}
^field_87.foreach[k;v]{
	^if(!$v.list){^field_87.delete[$k]}
}
$result[$field_87]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2822[src][locals]
$field_87[^hash::create[]]
$f[^file::load[text;$src]]
$json[^json:parse[^taint[as-is][$f.text]]]
$max(0)
$list[^table::create{field_43	end	text	field_2820}]
^json.field_2691.foreach[;v]{
	$name[$v.field_2692.field_2699]
    ^if($v.field_2692.field_2695){
    	$name[$v.field_2692.field_2695.field_2749 $v.field_2692.field_2695.field_2750]
    }
    $name[^name.trim[]]
	^v.field_2739.foreach[;field_2062]{
		^if($field_2062.field_2751 > $max){$max($field_2062.field_2751)}
		^list.append{^math:round($field_2062.field_2752 / 1254)	^math:round($field_2062.field_2751 / 1254)	$field_2062.text	$name}
	}
}
^list.sort($list.field_43)
$field_3653(^math:ceiling($max / 1254))
$field_1058(30)
^while($field_3653%$field_1058){
	^field_3653.inc[]
}

$field_87[^hash::create[]]
$field_1852(0)
^while($field_1852 < $field_3653){
	$field_87.[$field_1852][
		$.field_43($field_1852)
		$.field_2819[^field_3655[$field_1852]]
		$.end($field_1852 + $field_1058)
		$.list[^hash::create[]]
	]
	^field_1852.inc($field_1058)
}

^list.menu{
	$field_371($list.field_43)
	^field_87.foreach[;field_2062]{
		^if($field_2062.field_43 <= $field_371 && $field_2062.end > $field_371){
			$field_2062.list.[^field_2062.list._count[]][
				$.field_1852($field_371)
				$.field_2819[^field_3655[$field_371]]
				$.text[$list.text]
				$.field_2820[$list.field_2820]
			]
			^break[]
		}
	}
}
^field_87.foreach[k;v]{
	^if(!$v.list){^field_87.delete[$k]}
}
$result[$field_87]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2602[src][locals]
$f[^file::load[text;$src]]
$json[^json:parse[^taint[as-is][$f.text]]]
$field_87[^hash::create[]]
^json.field_2691.foreach[;v]{
	$field_2748[^v.field_2692.field_2699.trim[]]
	$field_2693[$v.field_2692.field_2694]
	^if($v.field_2692.field_2695){
		$field_2748[$v.field_2692.field_2695.field_2749 $v.field_2692.field_2695.field_2750]
		$field_2693[$v.field_2692.field_2695.field_674]
	}
	^if(!^field_87.contains[$field_2693]){
		$field_87.[$field_2693][
			$.name[$field_2748]
			$.field_607(0)
			$.field_1182(0)
		]
	}
	^v.field_2739.foreach[;field_2062]{
		^field_87.[$field_2693].field_607.inc($field_2062.field_2751 - $field_2062.field_2752)
		^field_87.[$field_2693].field_1182.inc(^field_2062.field_1182._count[])
	}
}
$field_3015(0)
^field_87.foreach[;v]{
	^field_3015.inc($v.field_607)
}
^field_87.foreach[;v]{
	$v.field_2614(^math:round($v.field_607 * 1004 / $field_3015))
}
^field_87.sort[;v]($v.field_607)[desc]
$result[$field_87]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2817[src][locals]
$json[^file::load[text;$src]]
$json[^json:parse[^taint[as-is][$json.text]]]
$max(0)
$list[^table::create{field_43	end	text	field_2820}]
^json.field_2392.foreach[;v]{
	$name[$v.name]
    $name[^name.trim[]]
    $field_43[^field_3681[$v.field_3456]]
    $end[^field_3681[$v.field_2577]]
	^if($end > $max){$max($end)}
	^list.append{$field_43	$end	$v.text	$name}
}
^list.sort($list.field_43)
$field_3653(^math:ceiling($max))
$field_1058(30)
^while($field_3653%$field_1058){
	^field_3653.inc[]
}

$field_87[^hash::create[]]
$field_1852(0)
^while($field_1852 < $field_3653){
	$field_87.[$field_1852][
		$.field_43($field_1852)
		$.field_2819[^field_3655[$field_1852]]
		$.end($field_1852 + $field_1058)
		$.list[^hash::create[]]
	]
	^field_1852.inc($field_1058)
}

^list.menu{
	$field_371($list.field_43)
	^field_87.foreach[;field_2062]{
		^if($field_2062.field_43 <= $field_371 && $field_2062.end > $field_371){
			$field_2062.list.[^field_2062.list._count[]][
				$.field_1852($field_371)
				$.field_2819[^field_3655[$field_371]]
				$.text[$list.text]
				$.field_2820[$list.field_2820]
			]
			^break[]
		}
	}
}
^field_87.foreach[k;v]{
	^if(!$v.list){^field_87.delete[$k]}
}
$result[$field_87]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3655[field_1852][locals]
$field_1852(^math:round($field_1852))
$m(^math:floor($field_1852 / 60))
^field_1852.dec($m * 60)
^if($field_1852 < 10){$field_1852[0$field_1852]}
$result[${m}:$field_1852]

@field_3664[s][locals]
$s[^s.replace[s;]]
$result(^math:round($s))

@field_3681[field_607][locals]
$t[^field_607.split[.;field_1695]]
$t[^t.0.split[:;field_1695]]
$result($t.0 * 60 * 60 + $t.1 * 60 + $t.2)
