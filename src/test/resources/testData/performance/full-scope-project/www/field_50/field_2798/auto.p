@field_238[]
$uid[???]
^if(def $form:id){
	$uid[^string:sql{select field_2132 from field_1785 where id = '$form:id' order by field_2208 limit 1}[$.field_408[]]]
}(def $form:uid){
	$uid[$form:uid]
}
# Тестовый комментарий
# Тестовый комментарий
# $.limit(1) Тестовый комментарий
# $.offset(0) Тестовый комментарий
# $.field_2375(1) Тестовый комментарий
# Тестовый комментарий
$item[^get_item[
	$.field_2132[$uid]
	$.field_2799(true)
	$.field_674[field_1806]
]]


$result[
	$.field_686(false)
	$.text[]
	$.dt[^date::now[]]
]

^if($item){
	$result.field_686(true)

	^item.items.foreach[;v]{
		^v.files.foreach[;field_2185]{
			^if($field_2185.field_2531){
				$field_2505[^field_2800[$field_2185]]
				^if(def $field_2505 && (!def $result.text || ^field_2505.length[] > ^result.text.length[])){
					$result.text[$field_2505]
				}
			}
		}
	}
}

$response:content-type[application/json]
$result[^json:string[$result]]


@field_2800[field_2553][locals]
$result[]

# Тестовый комментарий
# Тестовый комментарий
^if(def $field_2553.sourcePath && -f $field_2553.sourcePath){
	^try{
		$result[^field_2814[$field_2553]]
	}{
		$field_46.field_348(1)
		$result[]
	}
	^if(def $result){^return[$result]}
}

^if(def $field_2553.field_2376 && -f $field_2553.field_2376){
	^try{
		$result[^field_2815[$field_2553]]
	}{
		$field_46.field_348(1)
		$result[]
	}
	^if(def $result){^return[$result]}
}

^if(def $field_2553.field_2378 && -f $field_2553.field_2378){
	^try{
		$result[^field_2816[$field_2553]]
	}{
		$field_46.field_348(1)
		$result[]
	}
}


@field_2814[field_2553][locals]
$data[^field_2817[$field_2553.sourcePath]]
$result[]
^data.foreach[;v]{
	$field_2818(false)
	^v.list.foreach[;field_2062]{
		$result[$result^#0A^if(!$field_2818){$v.field_2819 }^if($field_2553.field_2600){$field_2062.field_2820^#0A}$field_2062.text]
		$field_2818(true)
	}
}
$result[^result.trim[]]


@field_2815[field_2553][locals]
$data[^field_2821[$field_2553.field_2376]]
$result[]
^data.foreach[;v]{
	$field_2818(false)
	^v.list.foreach[;field_2062]{
		$result[$result^#0A^if(!$field_2818){$v.field_2819 }$field_2062.text]
		$field_2818(true)
	}
}
$result[^result.trim[]]


@field_2816[field_2553][locals]
$data[^field_2822[$field_2553.field_2378]]
$result[]
^data.foreach[;v]{
	$field_2818(false)
	^v.list.foreach[;field_2062]{
		$result[$result^#0A^if(!$field_2818){$v.field_2819 }$field_2062.field_2820^#0A$field_2062.text]
		$field_2818(true)
	}
}
$result[^result.trim[]]
